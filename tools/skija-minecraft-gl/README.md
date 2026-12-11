# Skija 宿主 OpenGL 函数解析

从 v0.10.0 起，正式安装包默认用 Minecraft 当前 LWJGL 的 OpenGL 地址。Windows x64 和 ARM64 的 JNI 随 JAR 分发。Linux、macOS 和 Android 继续通过原生库准备流程下载对应的 JNI；桌面用户也可导入同版离线 ZIP。Android 启动器须提供 Minecraft 使用的桌面 OpenGL 接口。
正式包使用上游 Skija 0.143.18 Java API。Windows 的补丁 JNI 和 ICU 数据是 AtomLib 的私有资源，Linux、macOS 和 Android 的补丁 JNI 按原生清单获取。AtomLib 从已加载的 JNI 绑定 LWJGL 解析入口。启动器或其他模组先加载了没有该入口的 Skija 时，AtomLib 使用该库的默认 OpenGL 接口，并记录兼容日志。

发布构建由 `skija-host-gl.yml` 生成原生库，`prepare_release.py` 在构建输入里暂存 Windows JNI，并为在线下载与离线包生成摘要。用这些输入构建标准成品时，将 `ATOMLIB_SKIJA_HOST_GL` 指向脚本的 `--output` 目录。发行工作流读取同一提交中通过 CI 的成品和原生库附件。

## 实验构建与对照

实验接入 `versions/targets.json` 的八个 Minecraft 构建目标。Windows、Linux、macOS 和 Android 的 x64 与 ARM64 需要各自的 Skija JNI。它们共用 Skija 0.143.18 源码和 SkiaBuild `m143-da51f0d60e-5` 的对应静态库。以下示例从 AtomLib 工作树根目录构建 Windows x64，使用 Java 21、CMake、Ninja、Clang 和兼容的 Microsoft x64 C++ 库。

```powershell
$base = (New-Item -ItemType Directory -Force build/skija-mc-gl).FullName
$skija = Join-Path $base Skija
$patch = (Resolve-Path tools/skija-minecraft-gl/skija.patch).Path
git clone -c core.autocrlf=false --depth 1 --branch 0.143.18 https://github.com/HumbleUI/Skija.git $skija
git -C $skija apply --unidiff-zero --index $patch

# $skia 是 SkiaBuild 发布 ZIP 的解包目录，$clangCl 是 clang-cl.exe 的路径。
cmake -G Ninja -S "$skija/platform" -B "$base/native" -DCMAKE_BUILD_TYPE=Release `
    "-DCMAKE_CXX_COMPILER=$clangCl" "-DSKIA_DIR=$skia" -DSKIA_ARCH=x64
cmake --build "$base/native" --parallel

# $officialLib 是官方 0.9.0 Fabric 1.21.11 JAR，$annotations 是 JetBrains annotations JAR。
python tools/skija-minecraft-gl/package.py --skija-source $skija --dll "$base/native/skija.dll" `
    --stock-mod $officialLib --annotations $annotations --repo "$base/maven"

Set-Location platforms/1.21.11-fabric
$repo = "-PatomlibSkijaExperimentRepo=$base/maven"
.\gradlew.bat verifyArtifact $repo --no-daemon --console=plain
.\gradlew.bat hiddenGlTest $repo '-Datomlib.skija.useMinecraftGl=true' `
    --tests com.atom.lib.client.render.SkijaRenderBridgeTest `
    --tests com.atom.lib.client.render.GlStateScopeTest --no-daemon --console=plain
```

实验成品文件名以 `-win-skija-mc-gl.jar` 结尾。在独立实例里，用它替换 AtomLib，默认采用宿主 LWJGL 入口。做对照时可以添加 `-Datomlib.skija.useMinecraftGl=false` 使用 Skija 的默认入口。Windows x64 DLL 按内容摘要使用独立的 Skija 解包目录。日志中的 `Created Skija Minecraft GL context via LWJGL` 表示显式入口已完成上下文创建。

八个目标都可用各自的 Gradle 包装器和对应的 Java 版本执行示例构建。实验包输出到各端的 `build/experiment-libs`，Maven artifactId 以 `-win-skija-mc-gl` 结尾。Fabric 26.2、26.3 的 Vulkan 后端继续使用 Minecraft 的 Vulkan 实例、设备和队列。显式 GL 参数仅在 OpenGL 桥创建上下文时生效。

## 跨系统原生库

在固定的 Skija 源码上应用同一个补丁。Windows ARM64 用对应静态库生成 DLL，再向 `package.py` 加上 `--arm64-dll <DLL>`。构建发现仓库中的配对 ARM64 库后，将它替换到实验包中。Linux、macOS 和 Android 用对应 ABI 生成 `libskija.so` 或 macOS 的 `libskija.dylib`。GitHub Actions 的实验任务会构建 Linux 和 macOS JNI 并用宿主 LWJGL 绘制和回读像素。

把非 Windows 的补丁库放进一个目录，每份位于 `linux-x64`、`linux-arm64`、`macos-x64`、`macos-arm64`、`android-x64` 或 `android-arm64` 子目录。构建时额外传 `-PatomlibSkijaExperimentNatives=<目录>`，候选文件及 Maven artifactId 使用 `-mc-gl` 后缀。Android ELF 的加载段需要 16 KiB 对齐。启用实验后，AtomLib 按平台选择并校验已打包的 JNI。启动器已显式配置 Skija 路径时，该路径需要指向同一版本的补丁 JNI。

Windows 保留 WGL 快速路径，其他系统通过当前 LWJGL 的 OpenGL provider 解析函数地址。只向 provider 请求 OpenGL 函数，EGL 与 GLX 等窗口系统入口由宿主自己管理。

对照稳态优化时可额外启用 `-Datomlib.glscope.batchSamplers=true` 和 `-Datomlib.glscope.indexedTextureCapture=true`。前者在 OpenGL 4.4 或支持 `GL_ARB_multi_bind` 的设备上批量恢复连续纹理单元的采样器。后者在支持桌面 DSA 的设备上使用索引查询。两项默认关闭，驱动不具备相应能力时使用逐单元路径。

对于已核对的 LWJGL 3.3.3 内置 Windows provider，实验包将该 provider 的 OpenGL 模块句柄交给 Skija。JNI 从同一模块取得 `wglGetProcAddress`，在原生装配期解析函数，并先与当前 `GLCapabilities` 核对 `glGetString` 和 `glBindFramebuffer`。自定义 provider 和缺少 WGL 导出的模块沿用同步 Java 回调。两条显式路径都使用实验 Java API 的直接调用。

## 正式包对照

用同一份 AtomChat 1.1.0 和同一份存档的副本，分别给 `runSkijaGlExperiment` 传入正式 AtomLib 或实验 AtomLib。每次用新的运行目录。`atomlibGlExperimentLibrary`、`atomlibGlExperimentConsumer` 和 `atomlibGlExperimentRun` 分别指定两个 JAR 和运行目录。显式组另带 `-Datomlib.skija.useMinecraftGl=true`。

探针通过 Fabric 生产运行任务加载两个成品，并记录实际加载的 JAR 路径。它在固定视角下分别记录 HUD 和聊天面板的帧间隔，在采样区间外回读显示缓冲截图，接着调整窗口、关闭面板、退出并重进存档。`native-load.log` 记录加载的 DLL 路径，`evidence/frames.csv` 保存稳态帧间隔，`evidence/first-open.csv` 保存打开面板起始的 60 个呈现间隔。游戏日志记录首次创建上下文耗时和截图时的模糊渲染结果。

同上下文的配对创建测量可运行 `hiddenGlTest --tests com.atom.lib.client.render.SkijaContextCreationTest` 并加 `-Datomlib.skija.measureContextCreation=true`。使用实验 Maven 路径，采样保存到 `atomlibRenderEvidence` 指定目录。冷创建可先运行 `writeSkijaContextBenchmarkClasspath`，再在 JDK 21 新进程中用生成的 `classpath.txt` 运行同一个测试类的 `main`，参数为 `default` 或 `explicit`。
