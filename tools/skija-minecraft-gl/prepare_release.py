"""Stage verified upstream Skija JARs and the existing official desktop ZIPs."""
import argparse
import json
import shutil
import sys
from pathlib import Path
from zipfile import ZipFile

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "tools"))
from package_native_bundles import cached_archive, checked, identity, write_bundle

UPSTREAM = "0.143.18"
DESKTOP_LOCKS = {
    "default": "versions/native-artifacts.json",
    "26.1.2-fabric": "platforms/26.1.2-fabric/native-artifacts.json",
    "26.2-fabric": "platforms/26.2-fabric/native-artifacts.json",
    "26.3-fabric": "platforms/26.3-fabric/native-artifacts.json",
}


WINDOWS_ARCHIVES = {
    "arm64": {"size": 9958774, "sha256": "002fd46e071c499f7d72d76f17492177a6395e1ffd0e8f87da98c79b0c916b00"},
    "x64": {"size": 10583297, "sha256": "837f53c07fb50ff09198326e86ff3ccc0a4b070f0c28d99694c3b4e8a39fc01e"},
}


def load(path):
    return json.loads((ROOT / path).read_text(encoding="utf-8"))


def save(path, value):
    path.write_text(json.dumps(value, indent=2) + chr(10), encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--offline", action="store_true")
    args = parser.parse_args()
    work, downloads, bundles, manifests, windows = (args.output / name for name in
            ("work", "downloads", "bundles", "manifests", "windows"))
    for directory in (work, downloads, bundles, manifests, windows):
        directory.mkdir(parents=True, exist_ok=True)
    index = {}
    for arch, digest in WINDOWS_ARCHIVES.items():
        platform = f"windows-{arch}"
        name = f"skija-{platform}-{UPSTREAM}.jar"
        path = f"io/github/humbleui/skija-{platform}/{UPSTREAM}/{name}"
        artifact = {"name": name, **digest, "urls": [f"https://maven.aliyun.com/repository/central/{path}",
                    f"https://repo.maven.apache.org/maven2/{path}"]}
        directory = windows / platform
        directory.mkdir(exist_ok=True)
        with ZipFile(cached_archive(artifact, work, args.offline)) as jar:
            for file, key in (("skija.dll", "hostSkija"), ("icudtl.dat", "hostSkijaIcu")):
                data = jar.read(f"io/github/humbleui/skija/windows/{arch}/{file}")
                (directory / file).write_bytes(data)
                index[f"{platform}.{key}"] = {"file": {"path": f"META-INF/atomlib/skija/{platform}/{file}",
                        "packPath": f"skija/{UPSTREAM}/{file}", **identity(data)}}
    save(windows / "index.json", index)
    for target, path in {**DESKTOP_LOCKS, "android": "versions/android-native-artifacts.json"}.items():
        spec = load(path)
        for platform, plan in spec["platforms"].items():
            artifact = plan["skija"]
            if artifact["version"] != UPSTREAM:
                raise ValueError(f"Wrong Skija version for {platform}")
            name = f"skija-{platform}-{UPSTREAM}.jar"
            archive = cached_archive({**artifact, "name": name}, downloads, args.offline)
            with ZipFile(archive) as jar:
                member = artifact["file"]
                checked(jar.read(member["path"]), member, name)
            if target != "android":
                # Preserve the exact original SOURCES.txt before adding the GitHub fallback.
                shutil.copyfile(archive, work / name)
                bundle = plan["bundle"]
                dest = bundles / bundle["name"]
                write_bundle(platform, plan, work, dest, args.offline)
                checked(dest.read_bytes(), bundle, bundle["name"])
                bundle["urls"] = ["https://github.com/NoWordz/AtomLib-Mod/releases/download/v0.9.0/" + bundle["name"]]
            artifact["urls"].append(f"https://github.com/HumbleUI/Skija/releases/download/{UPSTREAM}/{name}")
        save(manifests / f"{target}.json", spec)


if __name__ == "__main__":
    main()
