#!/usr/bin/env python3
"""Build a deterministic AtomLib test-Maven archive for AC CI."""
from __future__ import annotations

import argparse, hashlib, json, os, zipfile
from pathlib import Path
from xml.etree import ElementTree

root = Path(__file__).resolve().parent.parent
version = next(line.split("=", 1)[1].strip() for line in (root / "gradle.properties").read_text().splitlines()
               if line.startswith("atomlib_version="))
parser = argparse.ArgumentParser(description=__doc__)
parser.add_argument('--maven', type=Path, default=root / 'build/test-maven')
parser.add_argument('--output', type=Path, default=root / 'build' / f'atomlib-input-{version}.zip')
targets = json.loads((root/'versions/targets.json').read_text())['targets']
skija_version = next(line.split('=', 1)[1].strip()
                     for line in (root/'versions/dependencies.properties').read_text().splitlines()
                     if line.startswith('skija='))
patched_version = f'{skija_version}-mcgl'
patched_modules = ('skija-shared', 'skija-windows-x64', 'skija-windows-arm64')
parser.add_argument('--target', action='append', choices=targets,
                    help='Pack only the selected platforms and the shared compile modules')
args = parser.parse_args()
source = args.maven.resolve()
output = args.output.resolve()
if not source.is_dir() or not any(source.rglob('*.jar')):
    parser.error(f'Maven input has no jars: {source}')
if output.is_relative_to(source):
    parser.error('Output must be outside the input Maven tree')
modules = ['core', 'runtime', 'ui', 'frontend-checker', *dict.fromkeys(args.target or targets)]
selected = []
platform_poms = []
for module in modules:
    artifact = f'atomlib-{module}'
    directory = source/'com/atom/lib'/artifact/version
    for extension in ('jar', 'pom', 'module'):
        required = directory/f'{artifact}-{version}.{extension}'
        if not required.is_file():
            parser.error(f'Missing current release artifact: {required}')
        if extension == 'pom' and module in targets:
            platform_poms.append(required)
        if args.target:
            selected.append(required)
    if not args.target:
        selected.extend(path for path in directory.rglob('*') if path.is_file())


def references_patched_skija(path):
    try:
        pom = ElementTree.parse(path)
    except (OSError, ElementTree.ParseError) as exc:
        parser.error(f'Cannot read platform POM {path}: {exc}')
    return any(dependency.findtext('{*}groupId') == 'io.github.humbleui'
               and dependency.findtext('{*}artifactId') in patched_modules
               and dependency.findtext('{*}version') == patched_version
               for dependency in pom.findall('./{*}dependencies/{*}dependency'))


# The workflow copies the staged dependencies into the selected Maven input.
# The published POMs also identify patched inputs when packaging without staging.
if os.environ.get('ATOMLIB_SKIJA_HOST_GL', '').strip() or any(map(references_patched_skija, platform_poms)):
    for artifact in patched_modules:
        directory = source/'io/github/humbleui'/artifact/patched_version
        for extension in ('jar', 'pom'):
            required = directory/f'{artifact}-{patched_version}.{extension}'
            if not required.is_file():
                parser.error(f'Missing patched Skija Maven artifact: {required}')
            selected.append(required)

output.parent.mkdir(parents=True, exist_ok=True)
with zipfile.ZipFile(output, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as archive:
    for path in sorted(selected):
        info = zipfile.ZipInfo(path.relative_to(source).as_posix(), (2020, 1, 1, 0, 0, 0))
        info.compress_type = zipfile.ZIP_DEFLATED
        info.external_attr = 0o644 << 16
        archive.writestr(info, path.read_bytes())
digest = hashlib.sha256(output.read_bytes()).hexdigest()
(output.with_suffix(output.suffix + ".sha256")).write_text(f"{digest}  {output.name}\n", encoding="ascii")
print(output)
print(digest)
