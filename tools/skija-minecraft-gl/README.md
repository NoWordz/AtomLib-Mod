# Windows x64 Skija 函数解析实验

目标是 Minecraft 1.21.11 Fabric，使用 Skija 0.143.18 和 SkiaBuild `m143-da51f0d60e-5` 的 Windows Release x64 静态库。示例从 AtomLib 工作树根目录运行，使用 Java 21、CMake、Ninja、Clang 和兼容的 Microsoft x64 C++ 库。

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
.\gradlew.bat distributionJar $repo --no-daemon --console=plain
.\gradlew.bat hiddenGlTest $repo '-Datomlib.skija.useMinecraftGl=true' `
    --tests com.atom.lib.client.render.SkijaRenderBridgeTest `
    --tests com.atom.lib.client.render.GlStateScopeTest --no-daemon --console=plain
```

实验成品文件名以 `-win-skija-mc-gl.jar` 结尾。在独立实例里，用它替换 AtomLib，再添加 JVM 参数 `-Datomlib.skija.useMinecraftGl=true`。移除参数会在同一个成品里选用 Skija 默认入口。Windows x64 DLL 按内容摘要使用独立的 Skija 解包目录。日志中的 `Created Skija Minecraft GL context via LWJGL` 表示显式入口已完成上下文创建。

## 正式包对照

用同一份 AtomChat 1.1.0 和同一份存档的副本，分别给 `runSkijaGlExperiment` 传入正式 AtomLib 或实验 AtomLib。每次用新的运行目录。`atomlibGlExperimentLibrary`、`atomlibGlExperimentConsumer` 和 `atomlibGlExperimentRun` 分别指定两个 JAR 和运行目录。显式组另带 `-Datomlib.skija.useMinecraftGl=true`。

探针通过 Fabric 生产运行任务加载两个成品，并记录实际加载的 JAR 路径。它在固定视角下分别记录 HUD 和聊天面板的帧间隔，在采样区间外回读显示缓冲截图，接着调整窗口、关闭面板、退出并重进存档。`native-load.log` 记录加载的 DLL 路径，`evidence/frames.csv` 保存稳态帧间隔，`evidence/first-open.csv` 保存打开面板起始的 60 个呈现间隔。游戏日志记录首次创建上下文耗时和截图时的模糊渲染结果。
