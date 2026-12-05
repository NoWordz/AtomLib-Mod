# Android Yoga natives

Each directory contains the two JNI libraries for the named LWJGL version. The
build selects only the version used by the Minecraft target and copies its ARM64
and x64 libraries into the installer. [`android-native-artifacts.json`](../../versions/android-native-artifacts.json)
pins their bytes and the upstream Skija downloads.

Build with Android NDK r27d for API 21 using
[`build_android_yoga.sh`](../../tools/build_android_yoga.sh) and the following
LWJGL source archives. Pass `arm64-v8a` or `x86_64` as the ABI and the LWJGL
version as the last argument.

| LWJGL | Source archive |
| --- | --- |
| 3.3.1 | [ad60275](https://codeload.github.com/LWJGL/lwjgl3/tar.gz/ad602750ad87939276d1889b28a757061e90715b) |
| 3.3.3 | [f0ec143](https://codeload.github.com/LWJGL/lwjgl3/tar.gz/f0ec1437a6149dae00eaa27c47268e5e4efb129f) |
| 3.4.1 | [b800ccf](https://codeload.github.com/LWJGL/lwjgl3/tar.gz/b800ccffab14396fc529ddb6c931b7c5c5226763) |
| 3.4.3 | [30fac9b](https://codeload.github.com/LWJGL/lwjgl3/tar.gz/30fac9b95f99cda97312232be25ba55297bf9951) |
