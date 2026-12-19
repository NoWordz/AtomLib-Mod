# 环星飞行 · AtomLib 宿主模板

[English](README_EN.md)

这是一个独立的 Fabric 1.21.1 客户端模组。进入世界按 **O** 打开，按 **空格** 或点击下方控制栏切换暂停和继续，按 **Esc** 关闭。再次打开会从起点开始。打开键可在「选项 → 控制 → 按键绑定 → 轨道观测」修改。

## 构建和运行

1. 复制本目录的全部文件，保留 `gradle/wrapper` 和启动脚本。把 `JAVA_HOME` 指向 JDK 21。
2. 解压 AtomLib 0.11.2 的 Maven 开发输入。让 `-PatomlibRepo` 指向直接包含 `com/atom/lib` 的目录。它应包含 `atomlib-1.21.1-fabric` 与 `atomlib-frontend-checker`。下面假定这个目录与本工程并列，名为 `atomlib-maven`。
3. 在工程根目录执行以下命令。首次构建需要取得 Gradle、Minecraft、Fabric 及其他公开依赖，本地缓存齐全后可加 `--offline`。

```powershell
.\gradlew.bat "-PatomlibRepo=../atomlib-maven" build
.\gradlew.bat "-PatomlibRepo=../atomlib-maven" runClient
```

macOS 和 Linux 可用 `sh ./gradlew -PatomlibRepo=../atomlib-maven build`，把 `build` 换成 `runClient` 即可运行。模板固定 Gradle 8.8、Loom 1.7.4、Yarn 1.21.1+build.3、Loader 0.16.9 和 Fabric API 0.116.13+1.21.1。

开发客户端由 Loom 解析依赖。实际安装时取 `build/libs/atomlibstarter-1.0.0.jar`，并另装匹配的 **AtomLib Fabric 1.21.1 0.11.2** 和 **Fabric API**。不需要把 Maven 输入、检查器或原生库复制到模组目录。

## 接入约定

- [StarterClient](src/main/java/com/niuqu/atomlibstarter/StarterClient.java) 注册按键，在客户端线程检查原生服务。准备期间会提示稍后重试，失败时会显示原因。
- [OrbitScreen](src/main/java/com/niuqu/atomlibstarter/OrbitScreen.java) 为每次打开建立独立资源作用域，通过共享桥打开 `RenderHost`，创建一次 `PageRenderer` 和区域句柄。每帧先提交下层批次，再准备布局并呈现。点击使用刚绘制的几何。关屏和停机时释放本窗口的资源，共享桥由平台管理。
- [OrbitArt](src/main/java/com/niuqu/atomlibstarter/OrbitArt.java) 把背景和控制栏分成两个稳定区域。文字和暂停状态是不可变输入。时钟只驱动 `plan.draw` 的卫星与尾迹，暂停保留当前位置。更换图像、字体或主题时，把影响像素的版本也放进对应输入。
- `atomlibRenderCheck` 已在构建和启动前启用严格检查。可用同一 Maven 参数运行 `atomlibRenderGuide` 查看接入说明。模板默认不启动 JFR 录制。

改成自己的项目时，同步替换包名、`StarterClient.ID`、`fabric.mod.json` 的 ID 和入口、语言包目录、翻译键以及 `settings.gradle` 的工程名。
