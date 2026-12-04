"""Exercise versioned Maven archive selection while preserving the default repository."""

import hashlib
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import zipfile


ROOT = Path(__file__).resolve().parents[1]


def inventory(path):
    return {
        file.relative_to(path).as_posix(): hashlib.sha256(file.read_bytes()).hexdigest()
        for file in path.rglob("*") if file.is_file()
    }


version = next(
    line.split("=", 1)[1].strip()
    for line in (ROOT / "gradle.properties").read_text().splitlines()
    if line.startswith("atomlib_version=")
)
targets = json.loads((ROOT / "versions/targets.json").read_text())["targets"]
before = inventory(ROOT / "build/test-maven")
with tempfile.TemporaryDirectory() as directory:
    work = Path(directory)
    repo = work / "maven"
    expected = {}
    for module in ("core", "runtime", "ui", "frontend-checker", *targets):
        artifact = f"atomlib-{module}"
        for extension in ("jar", "pom", "module"):
            entry = f"com/atom/lib/{artifact}/{version}/{artifact}-{version}.{extension}"
            file = repo / entry
            file.parent.mkdir(parents=True, exist_ok=True)
            expected[entry] = f"{artifact} {version} {extension}".encode()
            file.write_bytes(expected[entry])
    (repo / "candidate.jar").write_bytes(b"outside the current versioned Maven input")
    output = work / "input.zip"
    command = [sys.executable, str(ROOT / "tools/package_maven_input.py"),
               "--maven", str(repo), "--output", str(output)]
    subprocess.run(command, check=True)
    with zipfile.ZipFile(output) as archive:
        assert set(archive.namelist()) == set(expected)
        assert all(archive.read(name) == data for name, data in expected.items())
    original = output.read_bytes()
    entry = f"com/atom/lib/atomlib-frontend-checker/{version}/atomlib-frontend-checker-{version}.jar"
    (repo / entry).unlink()
    incomplete = subprocess.run(command, capture_output=True, text=True)
    assert incomplete.returncode != 0 and "Missing current release artifact" in incomplete.stderr
    assert output.read_bytes() == original
    absent = subprocess.run(command[:2] + ["--maven", str(work / "missing"),
                                            "--output", str(output)], capture_output=True)
    assert absent.returncode != 0 and output.read_bytes() == original
assert before == inventory(ROOT / "build/test-maven")
print("PASS: current versioned artifacts selected, incomplete and absent repositories rejected")
