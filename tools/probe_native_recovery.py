"""Exercise the release JARs and actual release attachments in separate empty caches."""
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
from zipfile import ZipFile

from probe_desktop_natives import TARGETS, LOADER_LABELS, embedded_classpath


def main(root, system):
    jars = list((root / 'atomlib-platform-jars').rglob('*.jar'))
    if len(jars) != len(TARGETS):
        raise ValueError(f'Unexpected installation JARs: {jars}')
    with tempfile.TemporaryDirectory() as classes:
        deps = embedded_classpath(jars[0], Path(classes))
        subprocess.run(['javac', '-proc:none', '-cp', os.pathsep.join(map(str, deps)), '-d', classes,
                        'tools/native-probe/NativeRecoveryProbe.java'], check=True)
        checked_yoga = set()
        for target in TARGETS.values():
            prefix = f"atomlib-{LOADER_LABELS[target['loader']]}-{target['minecraft']}-v".lower()
            jar, = [p for p in jars if p.name.lower().startswith(prefix)]
            with ZipFile(jar) as archive:
                plans = json.loads(archive.read('META-INF/atomlib/native-artifacts.json'))['platforms']
                index = dict(line.split('=', 1) for line in archive.read(
                    'META-INF/atomlib/native-artifacts.properties').decode().splitlines())
            for arch in ('x64', 'arm64'):
                platform = system + '-' + arch
                if system == 'android':
                    name = index[platform + '.skija.urls'].split(',')[-1].split('/')[-1]
                    bundle = root / 'atomlib-skija-downloads' / name
                else:
                    bundle = root / 'atomlib-native-bundles' / plans[platform]['bundle']['name']
                cases = [['import', bundle]]
                if target['minecraft'] == '26.3':
                    cases.extend([['mirror'], ['auto']])
                    if system == 'android' and arch == 'x64':
                        host = root / 'linux-host.jar'
                        cp = os.pathsep.join(map(str, [classes, jar, host, *deps[1:]]))
                        with tempfile.TemporaryDirectory(dir='/data') as temp:
                            subprocess.run(['java', '-cp', cp, 'com.atom.lib.natives.NativeRecoveryProbe',
                                            system, arch, temp, 'android-client', bundle], check=True, timeout=60)
                elif system != 'android' and (arch, target['yoga']) not in checked_yoga:
                    cases.append(['yoga'])
                    checked_yoga.add((arch, target['yoga']))
                for extra in cases:
                    with tempfile.TemporaryDirectory() as cache:
                        print(jar.name, platform, extra, flush=True)
                        subprocess.run(['java', '-cp', classes + os.pathsep + str(jar),
                                        'com.atom.lib.natives.NativeRecoveryProbe', system, arch, cache, *extra],
                                       check=True, timeout=270)


if __name__ == '__main__':
    main(Path(sys.argv[1]), sys.argv[2])
