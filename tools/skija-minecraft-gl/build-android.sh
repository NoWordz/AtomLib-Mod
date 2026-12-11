#!/usr/bin/env bash
set -euo pipefail

case "$ABI" in
    x64) android_abi=x86_64; machine='Advanced Micro Devices X86-64' ;;
    arm64) android_abi=arm64-v8a; machine=AArch64 ;;
    *) echo "Unsupported Skija Android ABI: $ABI" >&2; exit 1 ;;
esac

toolchain="$SKIJA_ANDROID_NDK/build/cmake/android.toolchain.cmake"
llvm="$SKIJA_ANDROID_NDK/toolchains/llvm/prebuilt/linux-x86_64/bin"
native="$RUNNER_TEMP/native"
cmake -G Ninja -S "$RUNNER_TEMP/skija/platform" -B "$native" \
    -DCMAKE_BUILD_TYPE=Release -DCMAKE_TOOLCHAIN_FILE="$toolchain" \
    -DANDROID_ABI="$android_abi" -DANDROID_PLATFORM=android-33 -DANDROID_STL=c++_static \
    -DSKIA_DIR="$RUNNER_TEMP/skia" -DSKIA_ARCH="$ABI" \
    -DCMAKE_SHARED_LINKER_FLAGS="-Wl,-z,max-page-size=16384"
cmake --build "$native" --parallel 3

library="$native/libskija.so"
"$llvm/llvm-readelf" -hW "$library" | grep -E "Machine:[[:space:]]+$machine$"
"$llvm/llvm-readelf" -lW "$library" > "$native/program-headers.txt"
awk '$1 == "LOAD" { print; count++; if ($NF != "0x4000") invalid = 1 }
     END { exit !count || invalid }' "$native/program-headers.txt"
"$llvm/llvm-nm" -D --defined-only "$library" | grep -E ' Java_io_github_humbleui_skija_DirectContext__1nMakeGLWithResolver$'

mkdir -p "artifacts/android-$ABI"
cp "$library" "artifacts/android-$ABI/libskija.so"
sha256sum "artifacts/android-$ABI/libskija.so"
