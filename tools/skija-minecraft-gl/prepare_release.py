"""Stage the paired Skija build, per-platform downloads and existing desktop offline bundles."""

import argparse
import json
import shutil
import subprocess
import sys
from pathlib import Path
from urllib.request import Request, urlopen
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools"))
from package_native_bundles import LICENSES, cached_archive, identity, write_bundle
from verify_artifacts import verify_experimental_native

UPSTREAM = "0.143.18"
PATCHED = UPSTREAM + "-mcgl"
BASE = "https://github.com/NoWordz/AtomLib-Mod/releases/download"
CENTRAL = "https://repo.maven.apache.org/maven2"
DESKTOP_LOCKS = {
    "default": "versions/native-artifacts.json",
    "26.1.2-fabric": "platforms/26.1.2-fabric/native-artifacts.json",
    "26.2-fabric": "platforms/26.2-fabric/native-artifacts.json",
    "26.3-fabric": "platforms/26.3-fabric/native-artifacts.json",
}


def fetch(url, target):
    with urlopen(Request(url, headers={"User-Agent": "AtomLib-CI"}), timeout=60) as response, target.open("wb") as output:
        shutil.copyfileobj(response, output)


def native_archive(library, platform, archives, version):
    os_name, arch = platform.split("-")
    path = f"io/github/humbleui/skija/{os_name}/{arch}/{library.name}"
    data = library.read_bytes()
    verify_experimental_native(data, platform, library.name)
    name = f"skija-{platform}-{PATCHED}.jar"
    destination = archives / name
    with ZipFile(destination, "w", ZIP_DEFLATED, compresslevel=9) as archive:
        entries = {path: data}
        for license in LICENSES[:3]:
            entries[f"META-INF/licenses/{license}"] = (ROOT / "licenses" / license).read_bytes().replace(b"\r\n", b"\n")
        for member, contents in sorted(entries.items()):
            entry = ZipInfo(member, (1980, 1, 1, 0, 0, 0))
            entry.compress_type = ZIP_DEFLATED
            archive.writestr(entry, contents)
    return {
        "name": name,
        "version": PATCHED,
        "urls": [f"{BASE}/v{version}/{name}"],
        **identity(destination.read_bytes()),
        "file": {"path": path, "packPath": f"skija/{PATCHED}/{library.name}", **identity(data)},
    }


def read_lock(path):
    return json.loads((ROOT / path).read_text(encoding="utf-8"))


def write_lock(path, data):
    path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--inputs", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--maven", type=Path, default=ROOT / "build/test-maven")
    parser.add_argument("--skija-source", type=Path)
    parser.add_argument("--stock-mod", type=Path)
    parser.add_argument("--annotations", type=Path)
    args = parser.parse_args()
    version = read_lock(DESKTOP_LOCKS["default"])["release"]
    output = args.output.resolve()
    inputs = args.inputs.resolve()
    work = output / "work"
    archives = output / "downloads"
    bundles = output / "bundles"
    manifests = output / "manifests"
    for directory in (work, archives, bundles, manifests):
        directory.mkdir(parents=True, exist_ok=True)

    source = args.skija_source or work / "skija"
    if not args.skija_source:
        subprocess.run(["git", "clone", "-c", "core.autocrlf=false", "--quiet", "--depth", "1",
                        "--branch", UPSTREAM, "https://github.com/HumbleUI/Skija.git", source], check=True)
        subprocess.run(["git", "-C", source, "apply", "--unidiff-zero", Path(__file__).resolve().with_name("skija.patch")],
                       check=True)
    stock = args.stock_mod or work / "stock.jar"
    if not args.stock_mod:
        fetch(f"{BASE}/v0.9.0/atomlib-Fabric-1.21.11-v0.9.0.jar", stock)
    annotations = args.annotations or work / "annotations.jar"
    if not args.annotations:
        fetch(f"{CENTRAL}/org/jetbrains/annotations/24.0.1/annotations-24.0.1.jar", annotations)
    repo = output / "repo"
    subprocess.run([sys.executable, Path(__file__).with_name("package.py"), "--skija-source", source,
                    "--stock-mod", stock, "--annotations", annotations, "--repo", repo,
                    "--dll", inputs / "skija-mcgl-windows-x64/skija.dll",
                    "--arm64-dll", inputs / "skija-mcgl-windows-arm64/skija.dll"], check=True)
    shutil.copytree(repo, args.maven, dirs_exist_ok=True)

    artifacts = {}
    for os_name, library in (("linux", "libskija.so"), ("macos", "libskija.dylib"), ("android", "libskija.so")):
        for arch in ("x64", "arm64"):
            platform = f"{os_name}-{arch}"
            artifacts[platform] = native_archive(inputs / f"skija-mcgl-{platform}" / library, platform, archives, version)
    android = read_lock("versions/android-native-artifacts.json")
    for platform, plan in android["platforms"].items():
        plan["skija"] = artifacts[platform]
    write_lock(manifests / "android.json", android)

    for target, path in DESKTOP_LOCKS.items():
        spec = read_lock(path)
        for platform, plan in spec["platforms"].items():
            plan["skija"] = artifacts[platform]
            tag = "" if target == "default" else f"-{target}"
            if target == "26.2-fabric" and plan["yoga"] == read_lock(DESKTOP_LOCKS["26.1.2-fabric"])["platforms"][platform]["yoga"]:
                tag = "-26.1.2-fabric"
            name = f"atomlib-natives-{version}{tag}-{platform}.zip"
            bundle = bundles / name
            for yoga in plan["yoga"].values():
                cached_archive(yoga, work, False)
            shutil.copyfile(archives / artifacts[platform]["name"], work / artifacts[platform]["name"])
            write_bundle(platform, plan, work, bundle, True)
            plan["bundle"] = {"name": name, "urls": [], **identity(bundle.read_bytes())}
        write_lock(manifests / f"{target}.json", spec)


if __name__ == "__main__":
    main()
