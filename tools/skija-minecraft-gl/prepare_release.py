"""Stage the paired Skija build, per-platform downloads and existing desktop offline bundles."""

import argparse
import hashlib
import io
import json
import shutil
import sys
from pathlib import Path
from urllib.request import Request, urlopen
from zipfile import ZIP_DEFLATED, ZipFile, ZipInfo

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools"))
from package_native_bundles import LICENSES, cached_archive, identity, write_bundle
from verify_artifacts import verify_experimental_native
from package import OFFICIAL_MOD_SHA256, stock_jar

UPSTREAM = "0.143.18"
PATCHED = UPSTREAM + "-mcgl"
REUSED_NATIVE_RELEASE = {"0.10.0-hotfix": "0.10.0", "0.11.0": "0.10.0", "0.11.2": "0.10.0", "0.11.3": "0.10.0", "0.11.4": "0.10.0"}
BASE = "https://github.com/NoWordz/AtomLib-Mod/releases/download"
# Full downloads of the pinned archives were checked against their SHA-256.
# Preserve this order per archive. The canonical GitHub URL stays last.
HK_PROXY = "https://hk.gh-proxy.org/"
FASTGIT = "https://fastgit.cc/"
VERIFIED_MIRRORS = {
    "android-arm64": (HK_PROXY, FASTGIT),
    "android-x64": (FASTGIT,),
    "linux-x64": (FASTGIT, HK_PROXY),
    "linux-arm64": (HK_PROXY,),
    "macos-x64": (HK_PROXY, FASTGIT),
    "macos-arm64": (FASTGIT, HK_PROXY),
}

def native_urls(platform, canonical):
    return [*(mirror + canonical for mirror in VERIFIED_MIRRORS[platform]), canonical]

DESKTOP_LOCKS = {
    "default": "versions/native-artifacts.json",
    "26.1.2-fabric": "platforms/26.1.2-fabric/native-artifacts.json",
    "26.2-fabric": "platforms/26.2-fabric/native-artifacts.json",
    "26.3-fabric": "platforms/26.3-fabric/native-artifacts.json",
}


def fetch(url, target):
    with urlopen(Request(url, headers={"User-Agent": "AtomLib-CI"}), timeout=60) as response, target.open("wb") as output:
        shutil.copyfileobj(response, output)


def native_archive(library, platform, archives, version, published, local_published):
    os_name, arch = platform.split("-")
    path = f"io/github/humbleui/skija/{os_name}/{arch}/{library.name}"
    name = f"skija-{platform}-{PATCHED}.jar"
    destination = archives / name
    url = f"{BASE}/v{version}/{name}"
    if published:
        # Already distributed mods pin these exact bytes. A rebuild can change
        # both the binary and the archive even at the same source revision.
        if local_published:
            local = local_published / name
            if local.resolve() != destination.resolve():
                shutil.copyfile(local, destination)
        elif not destination.is_file() or identity(destination.read_bytes()) != published[name]:
            fetch(url, destination)
        digest = identity(destination.read_bytes())
        if digest != published[name]:
            raise ValueError(f"Published native archive differs: {name}")
        with ZipFile(destination) as archive:
            data = archive.read(path)
        verify_experimental_native(data, platform, library.name)
    else:
        data = library.read_bytes()
        verify_experimental_native(data, platform, library.name)
        with ZipFile(destination, "w", ZIP_DEFLATED, compresslevel=9) as archive:
            entries = {path: data}
            for license in LICENSES[:3]:
                entries[f"META-INF/licenses/{license}"] = (ROOT / "licenses" / license).read_bytes().replace(b"\r\n", b"\n")
            for member, contents in sorted(entries.items()):
                entry = ZipInfo(member, (1980, 1, 1, 0, 0, 0))
                entry.compress_type = ZIP_DEFLATED
                archive.writestr(entry, contents)
        digest = identity(destination.read_bytes())
    return {
        "name": name,
        "version": PATCHED,
        "urls": native_urls(platform, url),
        **digest,
        "file": {"path": path, "packPath": f"skija/{PATCHED}/{library.name}", **identity(data)},
    }


def read_lock(path):
    return json.loads((ROOT / path).read_text(encoding="utf-8"))


def write_lock(path, data):
    path.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")


def stage_windows(inputs, stock, output):
    if hashlib.sha256(stock.read_bytes()).hexdigest() != OFFICIAL_MOD_SHA256:
        raise ValueError("Expected the official AtomLib 0.9.0 Fabric 1.21.11 distribution JAR")
    index = {}
    with ZipFile(stock) as mod:
        for arch in ("x64", "arm64"):
            platform = f"windows-{arch}"
            directory = output / platform
            directory.mkdir(parents=True, exist_ok=True)
            dll = (inputs / f"skija-mcgl-{platform}" / "skija.dll").read_bytes()
            verify_experimental_native(dll, platform, "skija.dll")
            with ZipFile(io.BytesIO(stock_jar(mod, f"skija-{platform}"))) as upstream:
                icu = upstream.read(f"io/github/humbleui/skija/windows/{arch}/icudtl.dat")
            for name, data, key in (("skija.dll", dll, "hostSkija"),
                                    ("icudtl.dat", icu, "hostSkijaIcu")):
                (directory / name).write_bytes(data)
                index[f"{platform}.{key}"] = {
                    "file": {"path": f"META-INF/atomlib/skija-host-gl/{platform}/{name}",
                             "packPath": f"skija/host-gl/{PATCHED}/{name}", **identity(data)}
                }
    write_lock(output / "index.json", index)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--inputs", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--stock-mod", type=Path)
    parser.add_argument("--published-skija", type=Path, help="Local copies of already-published Skija archives")
    args = parser.parse_args()
    version = read_lock(DESKTOP_LOCKS["default"])["release"]
    native_release = REUSED_NATIVE_RELEASE.get(version, version)
    published_file = Path(__file__).with_name(f"published-v{native_release}.json")
    published = json.loads(published_file.read_text()) if published_file.exists() else None
    if (args.published_skija or native_release != version) and not published:
        parser.error(f"No published native inventory for v{native_release}")
    output = args.output.resolve()
    inputs = args.inputs.resolve()
    work = output / "work"
    archives = output / "downloads"
    bundles = output / "bundles"
    manifests = output / "manifests"
    for directory in (work, archives, bundles, manifests):
        directory.mkdir(parents=True, exist_ok=True)

    stock = args.stock_mod or work / "stock.jar"
    if not args.stock_mod:
        fetch(f"{BASE}/v0.9.0/atomlib-Fabric-1.21.11-v0.9.0.jar", stock)
    stage_windows(inputs, stock, output / "windows")

    artifacts = {}
    for os_name, library in (("linux", "libskija.so"), ("macos", "libskija.dylib"), ("android", "libskija.so")):
        for arch in ("x64", "arm64"):
            platform = f"{os_name}-{arch}"
            artifacts[platform] = native_archive(inputs / f"skija-mcgl-{platform}" / library, platform,
                                                 archives, native_release, published, args.published_skija)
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
            name = f"atomlib-natives-{native_release}{tag}-{platform}.zip"
            bundle = bundles / name
            for yoga in plan["yoga"].values():
                cached_archive(yoga, work, False)
            shutil.copyfile(archives / artifacts[platform]["name"], work / artifacts[platform]["name"])
            write_bundle(platform, plan, work, bundle, True)
            digest = identity(bundle.read_bytes())
            if published and digest != published[name]:
                raise ValueError(f"Offline bundle differs from the published v{native_release} asset: {name}")
            plan["bundle"] = {"name": name, "urls": [], **digest}
        write_lock(manifests / f"{target}.json", spec)


if __name__ == "__main__":
    main()
