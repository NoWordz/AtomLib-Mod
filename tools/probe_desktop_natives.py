"""Run the desktop native probe against each packaged mod, using the target JVM."""

import argparse
from hashlib import sha256
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
from urllib.request import urlopen
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
TARGETS = json.loads((ROOT / 'versions/targets.json').read_text(encoding='utf-8'))['targets']
LOADER_LABELS = {'forge': 'Forge', 'fabric': 'Fabric', 'neoforge': 'NeoForge'}
MAVEN_CENTRAL = 'https://repo.maven.apache.org/maven2'
PLATFORMS = {
    'macos-x64': 'macos', 'macos-arm64': 'macos-arm64',
    'linux-x64': 'linux', 'linux-arm64': 'linux-arm64',
    'windows-x64': 'windows', 'windows-arm64': 'windows-arm64',
}


def embedded_classpath(jar, directory):
    # Forge and NeoForge use Jar-in-Jar. Fabric exposes the same dependencies
    # from META-INF/jars. Use the bytes that actually shipped in the candidate.
    classpath = [jar]
    with ZipFile(jar) as archive:
        for entry in archive.namelist():
            if entry.startswith(('META-INF/jarjar/', 'META-INF/jars/')) and entry.endswith('.jar'):
                embedded = directory / Path(entry).name
                with embedded.open('xb') as output:
                    output.write(archive.read(entry))
                classpath.append(embedded)
    return classpath


def lwjgl_classpath(version, classifier, directory):
    # Minecraft supplies LWJGL core, which is intentionally absent from the mod.
    for name in (f'lwjgl-{version}.jar', f'lwjgl-{version}-natives-{classifier}.jar'):
        jar = directory / name
        url = f'{MAVEN_CENTRAL}/org/lwjgl/lwjgl/{version}/{name}'
        with urlopen(url, timeout=30) as response:
            jar.write_bytes(response.read())
        yield jar


def file_sha256(path):
    digest = sha256()
    with path.open('rb') as stream:
        for block in iter(lambda: stream.read(65536), b''):
            digest.update(block)
    return digest.hexdigest()


def select_bundle(jar, bundles, platform, yoga_version, game):
    with ZipFile(jar) as archive:
        manifest = json.loads(archive.read('META-INF/atomlib/native-artifacts.json'))
    plan = manifest['platforms'][platform]
    bundle = plan['bundle']
    path = bundles / bundle['name']
    if path.stat().st_size != bundle['size'] or file_sha256(path) != bundle['sha256']:
        raise ValueError(f'Offline bundle does not match {jar.name}: {path}')

    verified_libraries = {}
    for entry in (plan['skija']['file'], plan['yoga'][yoga_version]['file']):
        relative = Path(entry['packPath'])
        cache = game / 'atomlib/natives' / platform / relative.parent
        verified_libraries[relative.name] = (cache / entry['sha256'] / relative.name, entry['sha256'])
    return path, verified_libraries


def run_probe(java, classpath, game, platform, java_version, directory, mode,
              bundle=None, verified_libraries=None):
    directory.mkdir()
    source = 'offline' if mode in ('cold-offline', 'import', 'windows-import') else mode
    windows = platform.startswith('windows-')
    # A launcher can leave a path to a native it no longer supplies.
    extra_properties = [f'-Dskija.library.path={directory / "missing-skija"}'] if windows or mode == 'auto' else []
    import_args = [str(bundle)] if mode in ('import', 'windows-import') else []
    result = subprocess.run(
        [java, f'-Djava.io.tmpdir={directory}', f'-Djava.library.path={directory}',
         f'-Datomlib.natives.source={source}', *extra_properties, '-Xlog:library=info', '-cp', classpath,
         'PackagedNativeProbe', str(game), platform, java_version, mode, *import_args],
        cwd=game, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
        encoding='utf-8', errors='replace', timeout=100,
    )
    extension = 'dll' if windows else 'dylib' if platform.startswith('macos-') else 'so'
    prefix = '' if windows else 'lib'
    libraries = {f'{prefix}{library}.{extension}' for library in ('skija', 'lwjgl_yoga')}
    load_root = (directory if windows else game / 'atomlib/natives' / platform).resolve()
    loaded_paths = {}
    for line in result.stdout.splitlines():
        if '[library]' not in line:
            print(line, flush=True)
        if '[library] Loaded library ' in line:
            path = Path(line.split('Loaded library ', 1)[1].rsplit(', handle ', 1)[0])
            if path.name in libraries:
                print(line, flush=True)
                loaded_paths.setdefault(path.name, set()).add(path.resolve())
    result.check_returncode()
    loaded = {name for name, paths in loaded_paths.items() if any(path.is_relative_to(load_root) for path in paths)}
    expected = set() if mode == 'cold-offline' else libraries
    if loaded != expected:
        raise ValueError(f'{mode}: expected {sorted(expected)} loaded from {load_root}, got {sorted(loaded)}')
    if verified_libraries and mode != 'cold-offline':
        for name, (path, digest) in verified_libraries.items():
            path = path.resolve()
            if loaded_paths.get(name) != {path} or file_sha256(path) != digest:
                raise ValueError(f'{mode}: expected {name} to load from {path} with SHA-256 {digest}, '
                                 f'got {loaded_paths.get(name)}')
            print(f'PASS {mode} loaded {path} SHA-256 {digest}', flush=True)


def probe(target, jars, platform, directory, bundles=None):
    label = LOADER_LABELS[target['loader']]
    java_version = str(target['java'])
    prefix = f"atomlib-{label}-{target['minecraft']}-v".casefold()
    matches = [jar for jar in jars.rglob("*.jar") if jar.name.casefold().startswith(prefix)]
    if len(matches) != 1:
        raise ValueError(f"Expected one {prefix}*.jar, found {matches}")
    jar = matches[0]
    jdk = Path(os.environ[f'JAVA{java_version}_HOME']) / 'bin'
    suffix = '.exe' if os.name == 'nt' else ''
    game = directory / 'instance'
    game.mkdir()
    windows = platform.startswith('windows-')
    bundle = verified_libraries = None
    if bundles is not None and not windows:
        bundle, verified_libraries = select_bundle(jar, bundles, platform, target['yoga'], game)
    classpath = embedded_classpath(jar, directory)
    classpath.extend(lwjgl_classpath(target.get('lwjgl', target['yoga']), PLATFORMS[platform], directory))
    classpath_arg = os.pathsep.join(map(str, classpath))
    print(f'=== {jar.name} on {platform}, Java {java_version} ===', flush=True)
    subprocess.run([jdk / f'javac{suffix}', '-cp', classpath_arg, '-d', directory,
                    ROOT / 'tools/native-probe/PackagedNativeProbe.java'], check=True, timeout=90)

    # Each mode uses a fresh JVM. The verified instance cache survives into warm offline.
    modes = ('offline', 'windows-import') if windows else ('cold-offline', 'import' if bundle else 'auto', 'offline')
    for mode in modes:
        run_probe(jdk / f'java{suffix}', os.pathsep.join((str(directory), classpath_arg)),
                  game, platform, java_version, directory / mode, mode, jar if windows else bundle, verified_libraries)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('jars', type=Path)
    parser.add_argument('platform', choices=PLATFORMS)
    parser.add_argument('--bundles', type=Path, help='Use matching offline ZIPs for Linux and macOS instead of downloads')
    args = parser.parse_args()
    bundles = args.bundles.resolve() if args.bundles else None
    failed = []
    for name, target in TARGETS.items():
        try:
            with tempfile.TemporaryDirectory(prefix=f'atomlib-{target["loader"]}-') as scratch:
                probe(target, args.jars.resolve(), args.platform, Path(scratch), bundles)
        except (OSError, ValueError, KeyError, subprocess.SubprocessError) as error:
            print(f'FAIL {name}: {error}', file=sys.stderr, flush=True)
            failed.append(name)
    if failed:
        print(f'Failed on {args.platform}: {", ".join(failed)}', file=sys.stderr)
    return bool(failed)


if __name__ == '__main__':
    sys.exit(main())
