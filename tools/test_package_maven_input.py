"""Exercise release archive selection through the real command-line packager."""
import json
import os
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[1]
VERSION = next(line.split('=', 1)[1] for line in (ROOT/'gradle.properties').read_text().splitlines()
               if line.startswith('atomlib_version='))
TARGETS = list(json.loads((ROOT/'versions/targets.json').read_text(encoding='utf-8'))['targets'])
SHARED = ['core', 'runtime', 'ui', 'frontend-checker']
MODULES = [*SHARED, *TARGETS]
PATCHED_VERSION = next(line.split('=', 1)[1].strip()
                       for line in (ROOT/'versions/dependencies.properties').read_text().splitlines()
                       if line.startswith('skija=')) + '-mcgl'
PATCHED_MODULES = ['skija-shared', 'skija-windows-x64', 'skija-windows-arm64']


def release_entries(modules):
    return {f'com/atom/lib/atomlib-{module}/{VERSION}/atomlib-{module}-{VERSION}.{suffix}'
            for module in modules for suffix in ('jar', 'pom', 'module')}


def patched_entries():
    return {f'io/github/humbleui/{module}/{PATCHED_VERSION}/{module}-{PATCHED_VERSION}.{suffix}'
            for module in PATCHED_MODULES for suffix in ('jar', 'pom')}


class MavenArchiveTests(unittest.TestCase):
    def fixture(self, root, patched_target=None):
        for module in MODULES:
            artifact = f'atomlib-{module}'
            folder = root/'com/atom/lib'/artifact/VERSION
            folder.mkdir(parents=True)
            for suffix in ('jar', 'module'):
                (folder/f'{artifact}-{VERSION}.{suffix}').write_bytes(b'release fixture')
            dependencies = ''
            if module == patched_target:
                dependencies = ''.join(
                    '<dependency><groupId>io.github.humbleui</groupId>'
                    f'<artifactId>{name}</artifactId><version>{PATCHED_VERSION}</version></dependency>'
                    for name in PATCHED_MODULES)
            (folder/f'{artifact}-{VERSION}.pom').write_text(
                '<project xmlns="http://maven.apache.org/POM/4.0.0">'
                f'<dependencies>{dependencies}</dependencies></project>', encoding='utf-8')

    def put_patched_pair(self, root):
        for entry in patched_entries():
            path = root/entry
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(entry, encoding='utf-8')

    def run_packager(self, root, output, *options, staging=None):
        env = os.environ.copy()
        env.pop('ATOMLIB_SKIJA_HOST_GL', None)
        if staging is not None:
            env['ATOMLIB_SKIJA_HOST_GL'] = str(staging)
        return subprocess.run([sys.executable, str(ROOT/'tools/package_maven_input.py'),
                               '--maven', str(root), '--output', str(output), *options],
                              capture_output=True, text=True, env=env)

    def test_archive_contains_only_current_module_versions(self):
        with tempfile.TemporaryDirectory() as temporary:
            temp = Path(temporary)
            source = temp/'maven'
            self.fixture(source)
            old = source/'com/atom/lib/atomlib-ui/0.0.1/atomlib-ui-0.0.1.jar'
            old.parent.mkdir()
            old.write_bytes(b'unrelated old build')
            result = self.run_packager(source, temp/'input.zip')
            self.assertEqual(0, result.returncode, result.stderr)
            with ZipFile(temp/'input.zip') as archive:
                entries = archive.namelist()
                self.assertEqual(release_entries(MODULES), set(entries))
                self.assertNotIn(old.relative_to(source).as_posix(), entries)
            self.assertTrue((temp/'input.zip.sha256').is_file())

    def test_missing_required_module_does_not_produce_an_archive(self):
        with tempfile.TemporaryDirectory() as temporary:
            temp = Path(temporary)
            source = temp/'maven'
            self.fixture(source)
            (source/f'com/atom/lib/atomlib-frontend-checker/{VERSION}/atomlib-frontend-checker-{VERSION}.jar').unlink()
            result = self.run_packager(source, temp/'input.zip')
            self.assertNotEqual(0, result.returncode)
            self.assertIn('atomlib-frontend-checker', result.stderr)
            self.assertFalse((temp/'input.zip').exists())

    def test_selected_platform_pom_adds_only_the_patched_skija_pair(self):
        with tempfile.TemporaryDirectory() as temporary:
            temp = Path(temporary)
            source = temp/'maven'
            target, other = TARGETS[:2]
            self.fixture(source, patched_target=target)
            self.put_patched_pair(source)
            extra = source/'io/github/humbleui/types/0.2.0/types-0.2.0.jar'
            extra.parent.mkdir(parents=True)
            extra.write_bytes(b'unrelated dependency')
            for selected, expected in ((target, patched_entries()), (other, set())):
                with self.subTest(target=selected):
                    output = temp/f'{selected}.zip'
                    result = self.run_packager(source, output, '--target', selected)
                    self.assertEqual(0, result.returncode, result.stderr)
                    with ZipFile(output) as archive:
                        self.assertEqual(release_entries([*SHARED, selected]) | expected, set(archive.namelist()))
                        for entry in expected:
                            self.assertEqual((source/entry).read_bytes(), archive.read(entry))

    def test_patched_pom_requires_each_jar_and_pom_before_archive_creation(self):
        with tempfile.TemporaryDirectory() as temporary:
            temp = Path(temporary)
            source = temp/'maven'
            target = TARGETS[0]
            self.fixture(source, patched_target=target)
            for entry in sorted(patched_entries()):
                with self.subTest(missing=entry):
                    self.put_patched_pair(source)
                    (source/entry).unlink()
                    result = self.run_packager(source, temp/'input.zip', '--target', target)
                    self.assertNotEqual(0, result.returncode)
                    self.assertIn(Path(entry).name, result.stderr)
                    self.assertFalse((temp/'input.zip').exists())

    def test_host_gl_environment_requires_workflow_to_stage_the_pair_in_maven_input(self):
        with tempfile.TemporaryDirectory() as temporary:
            temp = Path(temporary)
            source = temp/'maven'
            staging = temp/'host-gl'
            self.fixture(source)
            self.put_patched_pair(staging/'repo')
            output = temp/'input.zip'
            result = self.run_packager(source, output, staging=staging)
            self.assertNotEqual(0, result.returncode)
            self.assertIn(PATCHED_VERSION, result.stderr)
            self.assertFalse(output.exists())
            self.put_patched_pair(source)
            result = self.run_packager(source, output, staging=staging)
            self.assertEqual(0, result.returncode, result.stderr)
            with ZipFile(output) as archive:
                self.assertEqual(release_entries(MODULES) | patched_entries(), set(archive.namelist()))


if __name__ == '__main__':
    unittest.main()
