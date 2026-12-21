"""Validate final loader jars recursively; never load Java classes or native code."""
import argparse
from collections import Counter
import hashlib
import io
import json
from pathlib import Path
import re
import struct
import sys
import xml.etree.ElementTree as ET
import zipfile

FONT_MAGIC = (b'\x00\x01\x00\x00', b'OTTO', b'ttcf', b'wOFF', b'wOF2', b'true', b'typ1')
FONT_EXT = {'.ttf', '.otf', '.ttc', '.woff', '.woff2', '.eot', '.pfb', '.pfa'}
# Direction F ships a subsetted Noto Sans SC as the default font package.
# Exactly these classpath entries are allowed at the top level of the dist
# jar, each pinned to its real sfnt magic; anything else font-like (any
# depth) stays a distribution error.
SHIPPED_FONTS = {
    'com/atom/lib/fonts/bundled-default.otf': b'\x00\x01\x00\x00',
    'com/atom/lib/fonts/bundled-default-bold.otf': b'OTTO',
}
_SHADER_ROOT = Path(__file__).resolve().parents[1]/'platforms/shared/src/main/resources/assets/atomlib/shaders'
SHIPPED_SHADERS = {f'assets/atomlib/shaders/{name}':(_SHADER_ROOT/name).read_bytes()
                   for name in ('backdrop/fullscreen.vert','backdrop/kawase.frag','backdrop/composite.frag',
                                'layer/composite.frag')}
_NATIVE_LOCK = Path(__file__).resolve().parents[1] / 'versions/native-artifacts.json'
_ANDROID_LOCK = _NATIVE_LOCK.with_name('android-native-artifacts.json')
_WINDOWS_SKIJA_ROOT = 'META-INF/atomlib/skija/'
_EXPERIMENTAL_SKIJA_ROOT = 'META-INF/atomlib/experimental-skija/'
_EXPERIMENTAL_SKIJA_SYMBOL = b'Java_io_github_humbleui_skija_DirectContext__1nMakeGLWithResolver'
_WGL_SYMBOL = b'Java_io_github_humbleui_skija_DirectContext__1nMakeGLWithWindowsModule'
_ANDROID_YOGA = {f'META-INF/atomlib/android/{arch}/liblwjgl_yoga.so': machine
                 for arch, machine in (('arm64', 183), ('x64', 62))}
_ANDROID_LICENSES = ('libcxx', 'libcxxabi', 'libunwind', 'compiler-rt')


def read_native_index(jar):
    index = {}
    for line in jar.read('META-INF/atomlib/native-artifacts.properties').decode('ascii').splitlines():
        key, sep, value = line.partition('=')
        if not sep or not re.fullmatch(r'[A-Za-z0-9_.-]+', key) or '\\' in value or key in index:
            raise ValueError(f'invalid or duplicate native index key: {key!r}')
        index[key] = value
    return index


def verify_download_order(platform, artifact):
    urls = artifact['urls']
    if artifact['version'].endswith('-mcgl'):
        origin = 'https://github.com/NoWordz/AtomLib-Mod/releases/download/'
        if (len(urls) < 2 or not urls[-1].startswith(origin)
                or not urls[-1].endswith('/' + artifact['name'])
                or any(not url.startswith('https://') or url.startswith('https://github.com/')
                       or not url.endswith('/' + urls[-1]) for url in urls[:-1])):
            raise ValueError(f'{platform}: expected Skija mirrors before the GitHub release asset')
    elif urls[-1].startswith('https://github.com/HumbleUI/'):
        name = f"skija-{platform}-{artifact['version']}.jar"
        if not urls[0].startswith('https://maven.aliyun.com/') or urls[-1] != f"https://github.com/HumbleUI/Skija/releases/download/{artifact['version']}/{name}":
            raise ValueError(f'{platform}: invalid upstream Skija mirror or release URL')
    elif artifact.get('name', '').startswith('lwjgl-yoga-'):
        if (len(urls) < 2 or not urls[0].startswith('https://maven.aliyun.com/')
                or not urls[-1].startswith('https://repo.maven.apache.org/')):
            raise ValueError(f'{platform}: expected Aliyun before Maven Central for Yoga')


def verify_native_manifest(jar, version, skija, yoga, native_manifest=None):
    expected = json.loads((native_manifest or _NATIVE_LOCK).read_text(encoding='utf-8'))
    if version != expected['release']:
        if native_manifest or _ANDROID_YOGA.keys() & set(jar.namelist()):
            raise ValueError('native manifest release differs from the mod version')
        return
    prefix = 'META-INF/atomlib/native-artifacts'
    if json.loads(jar.read(prefix + '.json')) != expected:
        raise ValueError('packaged native manifest differs from the versioned lock')
    index = read_native_index(jar)
    if index.get('yogaVersion') != yoga:
        raise ValueError(f'native index does not select Yoga {yoga}')
    for platform, plan in expected['platforms'].items():
        if plan['skija']['version'] != skija:
            raise ValueError(f'native manifest selects a different Skija on {platform}')
        if platform.startswith(('linux-', 'macos-')) and yoga not in plan['yoga']:
            raise ValueError(f'native manifest lacks Yoga {yoga} for {platform}')
        artifacts = {'skija': plan['skija'], **{f'yoga.{key}': val for key, val in plan['yoga'].items()}}
        for name, artifact in artifacts.items():
            verify_download_order(platform, artifact)
            fields = {field: artifact[field] for field in ('size', 'sha256') if field in artifact}
            fields.update(urls=','.join(artifact['urls']))
            fields.update({field: artifact['file'][field] for field in ('path', 'packPath')})
            fields.update({f'file.{field}': artifact['file'][field] for field in ('size', 'sha256')})
            if any(index.get(f'{platform}.{name}.{field}') != str(value) for field, value in fields.items()):
                raise ValueError(f'native index differs from the lock for {platform}.{name}')
        bundle = plan['bundle']
        if native_manifest and plan['skija']['urls'][-1].startswith('https://github.com/HumbleUI/'):
            origin = 'https://github.com/NoWordz/AtomLib-Mod/releases/download/v0.9.0'
            if bundle['urls'] != [origin + '/' + bundle['name']]:
                raise ValueError(f'{platform}: expected matching GitHub release ZIP for Yoga fallback')
        bundle_fields = dict(size=bundle['size'], sha256=bundle['sha256'], urls=','.join(bundle['urls']),
                             entries=','.join(f'{platform}.{name}' for name in artifacts))
        if any(index.get(f'{platform}.bundle.{field}') != str(value) for field, value in bundle_fields.items()):
            raise ValueError(f'native bundle index differs from the lock for {platform}')


def verify_android_natives(jar, entries, version, skija, yoga, android_native_manifest=None):
    expected = json.loads((android_native_manifest or _ANDROID_LOCK).read_text(encoding='utf-8'))
    if version != expected['release'] and not (_ANDROID_YOGA.keys() & entries.keys()):
        return
    index = read_native_index(jar)
    for component in _ANDROID_LICENSES:
        if entries[f'META-INF/licenses/Android-NDK-{component}-LICENSE.txt'] != 1:
            raise ValueError(f'missing or duplicate Android NDK notice for {component}')
    if index['yogaVersion'] != yoga:
        raise ValueError(f'native index does not select Yoga {yoga}')
    for platform, plan in expected['platforms'].items():
        if plan['skija']['version'] != skija or not plan['skija']['urls']:
            raise ValueError(f'Android Skija source invalid for {platform}')
        verify_download_order(platform, plan['skija'])
        for key, artifact in (('skija', plan['skija']), (f'yoga.{yoga}', plan['yoga'][yoga])):
            fields = {field: artifact[field] for field in ('size', 'sha256') if field in artifact}
            if 'urls' in artifact:
                fields['urls'] = ','.join(artifact['urls'])
            file = artifact['file']
            fields.update(path=file['path'], packPath=file['packPath'])
            fields.update({f'file.{field}': file[field] for field in ('size', 'sha256')})
            if any(index.get(f'{platform}.{key}.{field}') != str(value) for field, value in fields.items()):
                raise ValueError(f'Android native index differs from the lock for {platform}.{key}')
        file = plan['yoga'][yoga]['file']
        if entries[file['path']] != 1:
            raise ValueError(f'missing or duplicate bundled Android Yoga for {platform}')
        data = jar.read(file['path'])
        if len(data) != file['size'] or hashlib.sha256(data).hexdigest() != file['sha256']:
            raise ValueError(f'bundled Android Yoga differs from the lock for {platform}')
        if data[:6] != b'\x7fELF\x02\x01' or struct.unpack_from('<H', data, 18)[0] != _ANDROID_YOGA[file['path']]:
            raise ValueError(f'bundled Android Yoga architecture mismatch for {platform}')


def module_name(data):
    """Read the Module attribute's name; no JVM or external parser required."""
    count = struct.unpack_from('>H', data, 8)[0]
    pool, pos, index = {}, 10, 1
    while index < count:
        tag = data[pos]; pos += 1
        if tag == 1:
            length = struct.unpack_from('>H', data, pos)[0]; pos += 2
            pool[index] = data[pos:pos+length].decode('utf-8'); pos += length
        elif tag in (7, 8, 16, 19, 20):
            pool[index] = struct.unpack_from('>H', data, pos)[0]; pos += 2
        elif tag in (3, 4, 9, 10, 11, 12, 17, 18):
            pos += 4
        elif tag in (5, 6):
            pos += 8; index += 1
        elif tag == 15:
            pos += 3
        else:
            raise ValueError(f'unknown constant pool tag {tag}')
        index += 1
    pos += 6
    interfaces = struct.unpack_from('>H', data, pos)[0]; pos += 2 + 2*interfaces
    for _ in range(2):  # fields then methods
        members = struct.unpack_from('>H', data, pos)[0]; pos += 2
        for _ in range(members):
            pos += 6
            attrs = struct.unpack_from('>H', data, pos)[0]; pos += 2
            for _ in range(attrs):
                size = struct.unpack_from('>I', data, pos+2)[0]; pos += 6 + size
    attrs = struct.unpack_from('>H', data, pos)[0]; pos += 2
    for _ in range(attrs):
        name, size = struct.unpack_from('>HI', data, pos); pos += 6
        if pool.get(name) == 'Module':
            ref = struct.unpack_from('>H', data, pos)[0]
            return pool[pool[ref]]
        pos += size
    raise ValueError('module-info lacks Module attribute')


def expected_dependencies(skija, types, yoga, *, skija_experiment=None, skija_experiment_arm64=False):
    shared_skija = skija_experiment or skija
    result = {
        f'skija-shared-{shared_skija}.jar': ('io.github.humbleui', 'skija-shared', shared_skija),
        f'types-{types}.jar': ('io.github.humbleui', 'types', types),
        f'lwjgl-yoga-{yoga}.jar': ('org.lwjgl', 'lwjgl-yoga', yoga),
    }
    for arch, classifier in [('x64', 'natives-windows'), ('arm64', 'natives-windows-arm64')]:
        native_skija = shared_skija if arch == 'x64' or skija_experiment_arm64 else skija
        result[f'skija-windows-{arch}-{native_skija}.jar'] = ('io.github.humbleui', f'skija-windows-{arch}', native_skija)
        # JarJar identifiers have no classifier field. Include the classifier in
        # the selection identity, or the loader selects just one of these jars.
        result[f'lwjgl-yoga-{yoga}-{classifier}.jar'] = ('org.lwjgl', f'lwjgl-yoga-{classifier}', yoga)
    return result


def verify_windows_skija(jar, entries, version):
    index = read_native_index(jar)
    expected = set()
    for platform in ('windows-x64', 'windows-arm64'):
        for name, item in (('skija.dll', 'hostSkija'), ('icudtl.dat', 'hostSkijaIcu')):
            path = f'{_WINDOWS_SKIJA_ROOT}{platform}/{name}'
            expected.add(path)
            if entries[path] != 1:
                raise ValueError(f'missing or duplicate Windows Skija resource: {path}')
            data = jar.read(path)
            prefix = f'{platform}.{item}'
            fields = {'path': path, 'packPath': f'skija/{version}/{name}',
                      'file.size': str(len(data)), 'file.sha256': hashlib.sha256(data).hexdigest()}
            if not all(index.get(f'{prefix}.{key}') == value for key, value in fields.items()):
                raise ValueError(f'Windows Skija resource differs from its index: {path}')
            if name == 'skija.dll':
                machine = 0x8664 if platform == 'windows-x64' else 0xaa64
                pe = int.from_bytes(data[0x3c:0x40], 'little')
                if (int.from_bytes(data[pe+4:pe+6], 'little') != machine or
                        b'Java_io_github_humbleui_skija_DirectContext__1nMakeGL' not in pe_export_names(data)
                        or _EXPERIMENTAL_SKIJA_SYMBOL in data):
                    raise ValueError(f'Not an upstream Windows Skija DLL: {platform}')
            elif data[2:4] != b'\xda\x27':
                raise ValueError(f'Windows Skija ICU resource has an invalid header: {path}')
    if expected != {name for name in entries if name.startswith(_WINDOWS_SKIJA_ROOT) and not name.endswith('/')}:
        raise ValueError('unexpected Windows Skija resource')


def verify_experimental_skija(jar, name, data):
    platform, filename = name.removeprefix(_EXPERIMENTAL_SKIJA_ROOT).split('/')
    verify_experimental_native(data, platform, filename)
    index = set(jar.read('META-INF/atomlib/native-artifacts.properties').decode('ascii').splitlines())
    key = platform + '.experimentalSkija'
    expected = {
        f'{key}.path={name}', f'{key}.packPath=skija/experimental/{filename}',
        f'{key}.file.size={len(data)}', f'{key}.file.sha256={hashlib.sha256(data).hexdigest()}',
    }
    if not expected <= index:
        raise ValueError('bundled Skija experiment does not match the runtime native index')


def verify_experimental_native(data, platform, filename):
    os_name, arch = platform.split('-')
    if os_name == 'windows':
        machine = {'x64': 0x8664, 'arm64': 0xAA64}[arch]
        pe = int.from_bytes(data[0x3c:0x40], 'little')
        valid = (filename == 'skija.dll' and data[:2] == b'MZ' and data[pe:pe + 4] == b'PE\0\0'
                 and int.from_bytes(data[pe + 4:pe + 6], 'little') == machine
                 and {_EXPERIMENTAL_SKIJA_SYMBOL, _WGL_SYMBOL} <= pe_export_names(data))
    elif os_name == 'macos':
        expected = {'x64': 0x01000007, 'arm64': 0x0100000C}[arch]
        valid = filename == 'libskija.dylib' and data[:4] == b'\xcf\xfa\xed\xfe'
        valid = valid and int.from_bytes(data[4:8], 'little') == expected
    elif os_name in ('linux', 'android'):
        expected = {'x64': 62, 'arm64': 183}[arch]
        valid = filename == 'libskija.so' and data[:6] == b'\x7fELF\x02\x01'
        valid = valid and int.from_bytes(data[18:20], 'little') == expected
    else:
        raise ValueError('unsupported Skija experiment platform')
    if not valid or _EXPERIMENTAL_SKIJA_SYMBOL + b'\0' not in data:
        raise ValueError('Skija experiment native has wrong architecture or JNI exports')
    if os_name == 'android':
        table, = struct.unpack_from('<Q', data, 32)
        stride, count = struct.unpack_from('<HH', data, 54)
        if stride != 56 or table + stride * count > len(data):
            raise ValueError('invalid Android ELF program headers')
        loads = [struct.unpack_from('<Q', data, offset + 48)[0]
                 for offset in range(table, table + stride * count, stride)
                 if struct.unpack_from('<I', data, offset)[0] == 1]
        if not loads or min(loads) < 16384:
            raise ValueError('Android Skija native requires 16 KiB load alignment')


def verify_experimental_inventory(jar, entries, expected_platforms):
    index = jar.read('META-INF/atomlib/native-artifacts.properties').decode('ascii').splitlines()
    declared = {}
    for line in index:
        key, _, path = line.partition('=')
        if key.endswith('.experimentalSkija.path'):
            platform = key.removesuffix('.experimentalSkija.path')
            if platform in declared or not path.startswith(f'{_EXPERIMENTAL_SKIJA_ROOT}{platform}/'):
                raise ValueError(f'invalid Skija experiment index entry: {key}')
            declared[platform] = path
    resources = {name for name in entries if name.startswith(_EXPERIMENTAL_SKIJA_ROOT) and not name.endswith('/')}
    if resources != set(declared.values()):
        raise ValueError('bundled Skija experiment resources and runtime index differ')
    if expected_platforms is not None and set(declared) != set(expected_platforms):
        raise ValueError('bundled Skija experiment platforms differ from the build inputs')


def pe_export_names(data):
    pe = struct.unpack_from('<I', data, 0x3c)[0]
    count, = struct.unpack_from('<H', data, pe + 6)
    optional_size, = struct.unpack_from('<H', data, pe + 20)
    optional = pe + 24
    if struct.unpack_from('<H', data, optional)[0] != 0x20b:
        raise ValueError('expected a PE32+ DLL')
    directory, size = struct.unpack_from('<II', data, optional + 112)
    if not directory or size < 40:
        raise ValueError('missing PE export directory')
    sections = [struct.unpack_from('<IIII', data, pos + 8) for pos in
                range(optional + optional_size, optional + optional_size + 40 * count, 40)]

    def offset(rva):
        for virtual_size, address, raw_size, start in sections:
            if address <= rva < address + min(virtual_size or raw_size, raw_size):
                result = start + rva - address
                if result < len(data):
                    return result
        raise ValueError('invalid PE export address')

    exports = offset(directory)
    names_count, = struct.unpack_from('<I', data, exports + 24)
    names_rva, = struct.unpack_from('<I', data, exports + 32)
    names = offset(names_rva)
    if names_count > (len(data) - names) // 4:
        raise ValueError('truncated PE export name table')
    result = set()
    for (name_rva,) in struct.iter_unpack('<I', data[names:names + names_count * 4]):
        start = offset(name_rva)
        result.add(data[start:data.index(b'\0', start)])
    return result


def verify_artifact(path, *, loader, version='0.1.0-beta', skija='0.143.18', types='0.2.0', yoga='3.3.1',
                    consumer=False, java=None, native_manifest=None, skija_experiment=None,
                    skija_experiment_arm64=False, skija_bundled_platforms=None, android_native_manifest=None,
                    official_skija=False):
    errors, classes, nested, modules = [], {}, {}, {}
    path = Path(path)
    expected = expected_dependencies(skija, types, yoga, skija_experiment=skija_experiment,
                                     skija_experiment_arm64=skija_experiment_arm64)
    if official_skija:
        expected = {name: spec for name, spec in expected.items() if not name.startswith('skija-windows-')}
    native_skija_version = skija_experiment or skija
    platform_java = java if java is not None else (17 if loader == 'forge' else 21)

    def error(message):
        errors.append(f'{path.name}: {message}')

    def scan(raw, location, depth=0):
        if depth > 8:
            error(f'nested depth exceeded: {location}')
            return
        try:
            z = zipfile.ZipFile(io.BytesIO(raw))
        except zipfile.BadZipFile:
            error(f'invalid jar: {location}')
            return
        with z:
            if depth and loader != 'fabric':
                descriptors = [n for n in z.namelist() if n.endswith('module-info.class')]
                try:
                    if descriptors:
                        identity = module_name(z.read(sorted(descriptors)[-1]))
                    else:
                        manifest = z.read('META-INF/MANIFEST.MF').decode() if 'META-INF/MANIFEST.MF' in z.namelist() else ''
                        match = re.search(r'^Automatic-Module-Name: (.+)$', manifest, re.MULTILINE)
                        identity = match[1].strip() if match else None
                    if identity:
                        if identity in modules:
                            error(f'duplicate JPMS module name {identity}: {modules[identity]}, {location}')
                        modules[identity] = location
                except (ValueError, KeyError, IndexError, struct.error) as exc:
                    error(f'invalid module descriptor: {location}: {exc}')
            entries = Counter(z.namelist())
            for name, count in entries.items():
                if count > 1 and not name.endswith('/'):
                    error(f'duplicate ZIP entry {location}!{name}')
            for info in z.infolist():
                name = info.filename
                if info.is_dir():
                    continue
                data = z.read(info)
                here = f'{location}!{name}'
                if consumer and (name.startswith('assets/atomlib/shaders/') or name.endswith(('.frag','.vert','.glsl'))):
                    error(f'consumer bundles shader: {here}')
                if Path(name).suffix.lower() in FONT_EXT or data.startswith(FONT_MAGIC):
                    if not (depth == 0 and data.startswith(SHIPPED_FONTS.get(name, b'\0' * 5))):
                        error(f'font found: {here}')
                if name.endswith('.jar'):
                    if depth == 0:
                        nested[name] = data
                    if consumer:
                        error(f'consumer nested dependency: {here}')
                    scan(data, here, depth + 1)
                elif name.endswith('.class'):
                    if name.endswith('module-info.class'):
                        continue  # Each independent JPMS jar owns this descriptor.
                    if name in classes:
                        error(f'duplicate class {name} in {classes[name]} and {here}')
                    classes[name] = here
                    if name.startswith(('com/atom/chat/', 'com/atomchat/')):
                        error(f'AC class: {here}')
                    if name.startswith('com/ibm/icu/'):
                        error(f'ICU must come from the host or declared dependency: {here}')
                    if name.endswith('/AtomLibMod.class') and any(s in data for s in (b'net/minecraft/client/', b'io/github/humbleui/', b'org/lwjgl/', b'AtomLibRuntime')):
                        error(f'unsafe common entrypoint signature or native initialization: {here}')
                    if name.startswith('org/lwjgl/') and not name.startswith('org/lwjgl/util/yoga/'):
                        error(f'LWJGL core or unrelated module: {here}')
                    if consumer and name.startswith(('io/github/humbleui/', 'org/lwjgl/', 'com/atom/lib/')):
                        error(f'consumer bundles library class: {here}')
                    limit = 61 if depth else platform_java + 44
                    if len(data) < 8 or data[:4] != b'\xca\xfe\xba\xbe' or struct.unpack('>H', data[6:8])[0] > limit:
                        error(f'bytecode exceeds Java {limit - 44}: {here}')
                elif name.endswith(('.so', '.dylib')) or data.startswith((b'\x7fELF', b'\xcf\xfa\xed\xfe')):
                    if not depth and not consumer and skija_experiment and name.startswith(_EXPERIMENTAL_SKIJA_ROOT):
                        try:
                            verify_experimental_skija(z, name, data)
                        except (KeyError, ValueError, struct.error) as exc:
                            error(f'{here}: {exc}')
                    elif depth or consumer or name not in _ANDROID_YOGA:
                        error(f'unsupported native: {here}')
                elif name.lower().endswith('.dll'):
                    if official_skija and not depth and not consumer and name.startswith(_WINDOWS_SKIJA_ROOT):
                        continue  # Verify the private, indexed resources together below.
                    arch = 'arm64' if '/arm64/' in name else 'x64' if '/x64/' in name else None
                    wanted = 0xaa64 if arch == 'arm64' else 0x8664
                    try:
                        offset = struct.unpack_from('<I', data, 0x3c)[0]
                        machine = struct.unpack_from('<H', data, offset + 4)[0]
                        if data[:2] != b'MZ' or data[offset:offset+4] != b'PE\0\0' or machine != wanted or arch is None:
                            raise ValueError()
                    except (ValueError, struct.error):
                        error(f'PE architecture mismatch: {here}')
                    if depth == 0:
                        error(f'loose native outside registered jar: {here}')
            if depth:
                return
            if consumer:
                return
            try:
                verify_native_manifest(z, version, native_skija_version if android_native_manifest else skija,
                                       yoga, native_manifest)
                verify_android_natives(z, entries, version,
                                       native_skija_version if android_native_manifest else skija,
                                       yoga, android_native_manifest)
                if official_skija:
                    verify_windows_skija(z, entries, native_skija_version)
                if skija_experiment:
                    verify_experimental_inventory(z, entries, skija_bundled_platforms)
            except (KeyError, TypeError, ValueError) as exc:
                error(f'missing/invalid native manifest: {exc}')
            for name in SHIPPED_FONTS:
                if entries[name] != 1:
                    error(f'missing or duplicate default font: {name}')
            for name,wanted in SHIPPED_SHADERS.items():
                if entries[name] != 1:
                    error(f'missing or duplicate required shader: {name}')
                elif z.read(name) != wanted:
                    error(f'incorrect shader bytes: {name}')
            try:
                if loader == 'fabric':
                    meta = json.loads(z.read('fabric.mod.json'))
                    if meta.get('id') != 'atomlib' or meta.get('version') != version:
                        error('mod identity/version mismatch')
                    if meta.get('environment') != '*':
                        error('environment must permit harmless server installation')
                    if not meta.get('entrypoints', {}).get('client') or meta.get('entrypoints', {}).get('main'):
                        error('client entrypoint missing or unsafe main entrypoint')
                    registered = [r['file'] for r in meta.get('jars', [])]
                    identities = []
                else:
                    records = json.loads(z.read('META-INF/jarjar/metadata.json'))['jars']
                    registered = [r['path'] for r in records]
                    identities = [(r['identifier']['group'], r['identifier']['artifact']) for r in records]
                    if len(identities) != len(set(identities)):
                        error('JarJar identifier collision (classifiers must be distinct)')
                    for r in records:
                        spec = expected.get(Path(r['path']).name)
                        if spec and (tuple(r['identifier'].get(k) for k in ('group', 'artifact')) != spec[:2] or r['version']['artifactVersion'] != spec[2] or r['version']['range'] != f'[{spec[2]}]'):
                            error(f'registration identifier/version mismatch: {r["path"]}')
                    toml = z.read('META-INF/neoforge.mods.toml' if loader == 'neoforge' else 'META-INF/mods.toml').decode('utf-8')
                    if not re.search(r'modId\s*=\s*"atomlib"', toml) or not re.search(r'version\s*=\s*"' + re.escape(version) + r'"', toml):
                        error('mod identity/version mismatch')
                if Counter(registered) != Counter(nested.keys()):
                    error('nested registration does not match included jars')
            except (KeyError, ValueError, TypeError) as exc:
                error(f'missing/invalid registration or mod metadata: {exc}')

    try:
        scan(path.read_bytes(), path.name)
    except OSError as exc:
        return [f'{path}: {exc}']
    if consumer:
        return errors
    names = Counter(Path(n).name for n in nested)
    for name in expected:
        if names[name] != 1:
            error(f'missing or duplicate dependency: {name}')
    for n in names:
        if n not in expected:
            error(f'unexpected nested dependency: {n}')
    for n, data in nested.items():
        name = Path(n).name
        if name not in expected:
            continue
        try:
            with zipfile.ZipFile(io.BytesIO(data)) as z:
                if name.startswith('skija-windows-'):
                    arch = 'arm64' if '-arm64-' in name else 'x64'
                    base = f'io/github/humbleui/skija/windows/{arch}/skija'
                    dll_name = base + '.dll'
                    native_version = expected[name][2]
                    if dll_name not in z.namelist():
                        error(f'native path mismatch: {n}')
                    elif native_version == skija_experiment:
                        dll = z.read(dll_name)
                        native_version += '-' + hashlib.sha256(dll).hexdigest()
                        if not {_EXPERIMENTAL_SKIJA_SYMBOL, _WGL_SYMBOL} <= pe_export_names(dll):
                            error(f'missing Skija experimental JNI exports: {n}')
                    if z.read(base + '.version').decode().strip() != native_version:
                        error(f'Skija native version mismatch: {n}')
                if name.startswith('lwjgl-yoga-'):
                    manifest = z.read('META-INF/MANIFEST.MF').decode()
                    if f'Specification-Version: {yoga}' not in manifest.splitlines():
                        error(f'Yoga version mismatch: {n}')
                    if loader != 'fabric' and name == f'lwjgl-yoga-{yoga}.jar':
                        if any(entry.endswith('module-info.class') for entry in z.namelist()):
                            error(f'Yoga client module descriptor is not safe on dedicated servers: {n}')
                        if not {'Automatic-Module-Name: org.lwjgl.yoga', 'FMLModType: LIBRARY'} <= set(manifest.splitlines()):
                            error(f'Yoga binding is not the automatic loader library: {n}')
                    if 'natives-windows' in name:
                        arch = 'arm64' if 'natives-windows-arm64' in name else 'x64'
                        wanted = f'windows/{arch}/org/lwjgl/yoga/lwjgl_yoga.dll'
                        dlls = [p for p in z.namelist() if p.endswith('.dll')]
                        if dlls != [wanted]:
                            error(f'Yoga native path mismatch: {n}')
        except (KeyError, ValueError, zipfile.BadZipFile, struct.error) as exc:
            error(f'missing dependency content/version: {n}: {exc}')
    for required in ('io/github/humbleui/skija/Canvas.class', 'io/github/humbleui/skija/Font.class', 'io/github/humbleui/types/Rect.class', 'org/lwjgl/util/yoga/Yoga.class'):
        if required not in classes:
            error(f'missing dependency API: {required}')
    return errors


def verify_pom(path, *, skija, types, yoga, icu='71.1', skija_experiment=None, skija_experiment_arm64=False):
    errors = []
    try:
        root = ET.parse(path).getroot()
    except (OSError, ET.ParseError) as exc:
        return [f'POM: {exc}']
    for element in root.iter():
        element.tag = element.tag.split('}')[-1]
    deps = {}
    for dep in root.findall('./dependencies/dependency'):
        key = (dep.findtext('groupId'), dep.findtext('artifactId'), dep.findtext('classifier'))
        if key in deps:
            errors.append(f'POM duplicate dependency: {key}')
        deps[key] = (dep.findtext('version'), dep.findtext('scope', 'compile'))
        if key[:2] == ('com.ibm.icu', 'icu4j') and dep.findtext('optional', 'false').strip().lower() != 'false':
            errors.append('POM ICU dependency must not be optional')
        if key[0] == 'com.atom.lib' or key[:2] == ('org.lwjgl', 'lwjgl'):
            errors.append(f'POM exposes merged module or MC LWJGL core: {key}')
    for key, version in [(('io.github.humbleui','skija-shared'),skija_experiment or skija), (('io.github.humbleui','types'),types), (('org.lwjgl','lwjgl-yoga'),yoga)]:
        if deps.get((*key, None)) != (version, 'compile'):
            errors.append(f'POM missing compile API dependency or incorrect version: {key}: {deps.get((*key, None))}')
    if skija_experiment:
        arm64 = skija_experiment if skija_experiment_arm64 else skija
        for arch, version in [('x64', skija_experiment), ('arm64', arm64)]:
            key = ('io.github.humbleui', f'skija-windows-{arch}', None)
            if deps.get(key) != (version, 'runtime'):
                errors.append(f'POM missing experimental Skija native dependency or incorrect version: {key}')
    if deps.get(('com.ibm.icu', 'icu4j', None)) != (icu, 'runtime'):
        errors.append(f'POM missing ICU runtime dependency or incorrect version: {deps.get(("com.ibm.icu", "icu4j", None))}')
    return errors


def verify_module_metadata(path, *, icu, skija=None, skija_experiment=None, skija_experiment_arm64=False, jar=None):
    try:
        data = json.loads(Path(path).read_text(encoding='utf-8'))
        runtime = [v for v in data['variants'] if v.get('name') == 'runtimeElements']
        dependencies = [d for v in runtime for d in v.get('dependencies', [])
                        if d.get('group') == 'com.ibm.icu' and d.get('module') == 'icu4j']
        if len(runtime) != 1 or len(dependencies) != 1 or dependencies[0].get('version', {}).get('requires') != icu:
            return [f'Gradle metadata missing/wrong ICU runtime dependency: {dependencies}']
        if skija_experiment:
            jar_sha256 = hashlib.sha256(Path(jar).read_bytes()).hexdigest()
            for variant_name in ('apiElements', 'runtimeElements'):
                variants = [v for v in data['variants'] if v.get('name') == variant_name]
                if len(variants) != 1:
                    return [f'Gradle metadata missing/duplicate {variant_name}']
                variant = variants[0]
                expected = {'skija-shared': skija_experiment}
                if variant_name == 'runtimeElements':
                    arm64 = skija_experiment if skija_experiment_arm64 else skija
                    expected.update({'skija-windows-x64': skija_experiment, 'skija-windows-arm64': arm64})
                found = [(d['module'], d['version']['requires']) for d in variant['dependencies']
                         if d.get('group') == 'io.github.humbleui' and d.get('module', '').startswith('skija-')]
                if Counter(found) != Counter(expected.items()):
                    return [f'Gradle metadata has wrong Skija dependencies in {variant_name}: {found}']
                files = variant['files']
                if len(files) != 1 or files[0].get('sha256') != jar_sha256:
                    return [f'Gradle metadata has wrong experiment JAR digest in {variant_name}']
    except (OSError, ValueError, TypeError, KeyError) as exc:
        return [f'Gradle metadata: {exc}']
    return []


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('jar', type=Path)
    parser.add_argument('--loader', choices=['forge','fabric','neoforge'], required=True)
    parser.add_argument('--version', default='0.3.0')
    parser.add_argument('--java', type=int)
    parser.add_argument('--skija', default='0.143.18')
    parser.add_argument('--official-skija', action='store_true')
    parser.add_argument('--skija-experiment')
    parser.add_argument('--skija-experiment-arm64', action='store_true')
    parser.add_argument('--skija-bundled-platform', action='append')
    parser.add_argument('--types', default='0.2.0')
    parser.add_argument('--icu', default='71.1')
    parser.add_argument('--yoga', required=True)
    parser.add_argument('--pom', type=Path)
    parser.add_argument('--module', type=Path)
    parser.add_argument('--consumer', action='store_true')
    parser.add_argument('--native-manifest', type=Path)
    parser.add_argument('--android-native-manifest', type=Path)
    args = parser.parse_args()
    errors = verify_artifact(args.jar, loader=args.loader, version=args.version, skija=args.skija, types=args.types,
                             yoga=args.yoga, consumer=args.consumer, java=args.java, native_manifest=args.native_manifest,
                             skija_experiment=args.skija_experiment, skija_experiment_arm64=args.skija_experiment_arm64,
                             skija_bundled_platforms=args.skija_bundled_platform,
                             android_native_manifest=args.android_native_manifest, official_skija=args.official_skija)
    if args.pom:
        errors += verify_pom(args.pom, skija=args.skija, types=args.types, yoga=args.yoga, icu=args.icu,
                             skija_experiment=args.skija_experiment, skija_experiment_arm64=args.skija_experiment_arm64)
    if args.module:
        errors += verify_module_metadata(args.module, icu=args.icu, skija=args.skija,
                                         skija_experiment=args.skija_experiment, skija_experiment_arm64=args.skija_experiment_arm64,
                                         jar=args.jar)
    if errors:
        print('\n'.join(errors), file=sys.stderr)
        return 1
    print(f'PASS {args.jar} ({args.loader}, consumer={args.consumer})')
    return 0


if __name__ == '__main__':
    sys.exit(main())
