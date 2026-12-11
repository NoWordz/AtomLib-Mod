"""Build the patched Skija Java class and package it with the Windows x64 DLL."""

import argparse
import hashlib
import io
import json
import os
from pathlib import Path
import subprocess
from zipfile import ZIP_DEFLATED, ZipFile

UPSTREAM = "0.143.18"
EXPERIMENT = UPSTREAM + "-mcgl"
OFFICIAL_MOD_SHA256 = "f5af6edc0a4d5e77590f10319fd8b9ae905dfd7d229e01a26cc0f7bd3d93f4c6"
SKIJA_COMMIT = "44c99d7a92fe68a29b3233f8ca55b0d29d8f6f68"
JAVA_ENTRY = "io/github/humbleui/skija/DirectContext.class"
RESOLVER_EXPORT = b"Java_io_github_humbleui_skija_DirectContext__1nMakeGLWithResolver\x00"
WGL_EXPORT = b"Java_io_github_humbleui_skija_DirectContext__1nMakeGLWithWindowsModule\x00"


def run(*args, **kwargs):
    return subprocess.run(args, check=True, **kwargs)


def stock_jar(mod, module):
    return mod.read(f"META-INF/jars/{module}-{UPSTREAM}.jar")


def publish(repo, module, stock, replacements):
    directory = repo / "io/github/humbleui" / module / EXPERIMENT
    directory.mkdir(parents=True, exist_ok=True)
    target = directory / f"{module}-{EXPERIMENT}.jar"
    temporary = target.with_suffix(".jar.tmp")
    with ZipFile(io.BytesIO(stock)) as source, ZipFile(temporary, "w", ZIP_DEFLATED) as output:
        metadata = json.loads(source.read("fabric.mod.json"))
        metadata["version"] = EXPERIMENT
        replacements["fabric.mod.json"] = json.dumps(metadata, ensure_ascii=False).encode("utf-8")
        missing = replacements.keys() - set(source.namelist())
        if missing:
            raise ValueError(f"Missing upstream entries in {module}: {missing}")
        for info in source.infolist():
            data = replacements[info.filename] if info.filename in replacements else source.read(info)
            output.writestr(info, data)
    temporary.replace(target)
    target.with_suffix(".pom").write_text(
        f"""<project xmlns="http://maven.apache.org/POM/4.0.0">
  <modelVersion>4.0.0</modelVersion>
  <groupId>io.github.humbleui</groupId>
  <artifactId>{module}</artifactId>
  <version>{EXPERIMENT}</version>
</project>
""", encoding="utf-8")
    print(f"{hashlib.sha256(target.read_bytes()).hexdigest()}  {target}")


def package_windows(repo, arch, stock, path):
    dll = path.read_bytes()
    machine = {"x64": 0x8664, "arm64": 0xaa64}[arch]
    pe = int.from_bytes(dll[0x3c:0x40], "little")
    if (dll[:2] != b"MZ" or dll[pe:pe + 4] != b"PE\x00\x00"
            or int.from_bytes(dll[pe + 4:pe + 6], "little") != machine
            or RESOLVER_EXPORT not in dll or WGL_EXPORT not in dll):
        raise ValueError(f"Expected a patched Windows {arch} Skija DLL")
    dll_sha = hashlib.sha256(dll).hexdigest()
    prefix = f"io/github/humbleui/skija/windows/{arch}/"
    publish(repo, f"skija-windows-{arch}", stock, {
        prefix + "skija.dll": dll,
        prefix + "skija.version": (EXPERIMENT + "-" + dll_sha + "\n").encode("ascii"),
    })
    print(f"{dll_sha}  {path}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--skija-source", type=Path, required=True)
    parser.add_argument("--dll", type=Path, required=True)
    parser.add_argument("--arm64-dll", type=Path)
    parser.add_argument("--stock-mod", type=Path, required=True)
    parser.add_argument("--annotations", type=Path, required=True)
    parser.add_argument("--repo", type=Path, required=True)
    args = parser.parse_args()

    source = args.skija_source
    revision = run("git", "-C", source, "rev-parse", "HEAD", capture_output=True, text=True).stdout.strip()
    if revision != SKIJA_COMMIT:
        raise ValueError(f"Expected Skija {SKIJA_COMMIT}, got {revision}")
    patch = Path(__file__).with_name("skija.patch").resolve()
    # Validate the applied diff, so native and Java builds can use the same checkout.
    actual = run("git", "-C", source, "diff", "-U0", "--binary", "HEAD", capture_output=True).stdout
    if actual.splitlines() != patch.read_bytes().splitlines():
        raise ValueError(f"Apply {patch} to a clean Skija {UPSTREAM} checkout")
    baseline = args.stock_mod.read_bytes()
    if hashlib.sha256(baseline).hexdigest() != OFFICIAL_MOD_SHA256:
        raise ValueError("Expected the official AtomLib 0.9.0 Fabric 1.21.11 distribution JAR")

    with ZipFile(io.BytesIO(baseline)) as mod:
        shared = stock_jar(mod, "skija-shared")
        windows = stock_jar(mod, "skija-windows-x64")

        scratch = args.repo.parent / "skija-java"
        scratch.mkdir(parents=True, exist_ok=True)
        upstream_jar = scratch / "skija-shared-upstream.jar"
        upstream_jar.write_bytes(shared)
        types = scratch / "types.jar"
        types.write_bytes(mod.read("META-INF/jars/types-0.2.0.jar"))
        run(Path(os.environ["JAVA_HOME"]) / "bin/javac", "--release", "8", "-proc:none",
            "-classpath", os.pathsep.join(map(str, (upstream_jar, types, args.annotations))),
            "-d", scratch, source / "shared/java/DirectContext.java")
        publish(args.repo, "skija-shared", shared, {JAVA_ENTRY: (scratch / JAVA_ENTRY).read_bytes()})
        package_windows(args.repo, "x64", windows, args.dll)
        if args.arm64_dll:
            package_windows(args.repo, "arm64", stock_jar(mod, "skija-windows-arm64"), args.arm64_dll)


if __name__ == "__main__":
    main()
