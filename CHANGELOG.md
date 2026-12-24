# Changelog

## v0.11.6

**修复**

- 在 Mali-G76 上使用 MobileGlues 2.0.1·Dev1（ANGLE、Vulkan 1.1.97、OpenGL ES 3.2）时，跳过矩形纹理的状态查询和绑定，规避进入世界时可能发生的崩溃。

----

**Fixed**

- Skip rectangle texture queries and binds on Mali-G76 with MobileGlues 2.0.1·Dev1 (ANGLE, Vulkan 1.1.97, OpenGL ES 3.2) to work around a possible crash when entering a world.

## v0.11.5

**更改**

- Windows、Linux、macOS 和 Android 改用官方 Skija 0.143.18，安装包不再依赖 MCGL 补丁库。
- Android 使用启动器指定的图形库时，AtomLib 只调整自己加载的 Skija，保留其他模组已接管的图形接口。
- Skija 优先从阿里云下载，依次回退到 Maven Central 和 HumbleUI GitHub，Android 离线导入请使用对应架构的官方 JAR。
- 加载 AtomLib 自带的原生库前检查 Skija Path 接口，拦截已知的 0.143.17 参数不匹配。

----

**Changed**

- Windows, Linux, macOS and Android now use official Skija 0.143.18 without the MCGL patch.
- On Android, AtomLib routes only its own Skija library through the launcher and preserves graphics interfaces owned by other mods.
- Skija downloads try Aliyun, Maven Central and then HumbleUI GitHub. For offline Android installs, import the official JAR for your architecture.
- Check the Skija Path interface before loading AtomLib’s native library to reject the known 0.143.17 signature mismatch.

## v0.11.4

**修复**

- Android、macOS 和 Linux 优先从镜像下载原生库。下载失败可在主菜单「AtomLib 原生库」重试，或导入 Android 原生 JAR、桌面离线 ZIP。Windows 解压失败可导入同版安装 JAR。
- 复用其他模组已加载的 Skija。优先使用 Minecraft 的 OpenGL 接口，缺少解析器或接口不受支持时才尝试 Skija 默认的系统 OpenGL 接口。

----

**Fixed**

- Android, macOS and Linux try mirrors before the original native download. Retry from **AtomLib native libraries** or import the Android native JAR or desktop ZIP. Windows can recover from an intact installation JAR of the same version.
- Reuse Skija loaded by another mod. Prefer Minecraft's OpenGL interface and try Skija's system GL only when the resolver is unavailable or the interface is unsupported.

## v0.11.3

**修复**

- Minecraft 1.20.1 的 Forge 和 Fabric 安装包统一使用 Yoga 3.3.3，适配桌面与安卓启动器的 LWJGL。
- 原生库准备完成后才初始化 Skija。Minecraft 的 OpenGL 绘制使用当前上下文的函数解析器。

----

**Fixed**

- Both Minecraft 1.20.1 distributions bundle Yoga 3.3.3 for desktop and Android launcher LWJGL compatibility.
- Initialize Skija after native preparation. Minecraft OpenGL rendering uses the current context's function resolver.

## v0.11.2

**修复**

- 使用二维纹理绑定结果验证颜色附件，修复旧版 Intel OpenGL 驱动在打开 Module-Shop 等界面时触发的渲染崩溃。

----

**Fixed**

- Validate color attachments through the 2D texture binding to avoid a rendering crash on older Intel OpenGL drivers when opening screens such as Module-Shop.

## v0.11.0

**新增**

- 开发期性能面板可分项查看缓存、重画、纹理借用和合成。八端独立模板演示持续动画，示例按键仅随模板提供。
- 可选 PageRenderer 复用 Yoga 布局，按声明输入局部重绘，并允许宿主插入自定义绘制。开发者可在编译前查看接入指南。
- 通过 RenderHost 共享 Minecraft 渲染桥，分别管理各宿主的离屏目标和图层预算。
- 新增 GpuLayer，可在 Skija 画布中绘制已缓存的前景，或通过 GLSL 按原尺寸局部合成。
- 构建时可检查宿主私建渲染桥、关闭平台单例等风险，JFR 可分开查看绘制回调和目标重建耗时。
- 新增按宿主区分的 JFR 诊断，记录图层复用、资源分配和提交状态。
- 可按宿主定义 UI 族群、按钮、开关、滑块、分段选择与动效，使用独立圆角、渐变、内外阴影、贝塞尔曲线和响应式布局。
- PaintCache 可按不可变输入复用前景，并在图层逐出时回放已录制的指令。

**性能**

- 内容版本未变化时复用 GPU 图层，省去重复绘制。同一背景快照在采样半径相同时可复用滤波结果。

----

**Added**

- The offline development panel breaks down cache preparation, redraw, texture borrowing and composition. Optional starters for all eight targets demonstrate continuous motion and own their demo key.
- The optional PageRenderer reuses Yoga layout, redraws regions from declared inputs and accepts custom drawing. A Gradle guide is available before compilation.
- Share Minecraft’s rendering bridge through RenderHost with separate offscreen targets and layer budgets for each host.
- Use GpuLayer to draw cached foregrounds on a Skija canvas or composite them at their original size with a local GLSL pass.
- Check host builds for private bridges and shared bridge shutdowns. JFR separates drawing callbacks from target rebuilds.
- Inspect layer reuse, allocations and submission status by host with JFR.
- Define host-scoped UI families, actions, toggles, sliders, segmented choices and motion with independent corners, gradients, inner and outer shadows, Bézier easing and responsive layouts.
- PaintCache reuses foregrounds from immutable inputs and can replay pending commands after eviction.

**Performance**

- Reuse GPU layers while content revisions are unchanged. Repeated draws of the same backdrop snapshot can also reuse filtering at the same radius.

## v0.10.0-hotfix

**修复**

- 恢复共享 Skija 的上游依赖坐标和版本，修复与 AtomSound 等内嵌 Skija 0.143.18 的模组同时安装时的依赖冲突。
- 由 AtomLib 管理 Minecraft LWJGL 接入所需的原生入口，已加载的上游 Skija 可继续使用其默认 OpenGL 接口。

----

**Fixed**

- Restored the upstream Skija coordinates and version to resolve dependency conflicts with AtomSound and other mods bundling Skija 0.143.18.
- Moved the Minecraft LWJGL resolver bindings into AtomLib and preserved default OpenGL loading when upstream Skija is already loaded.

## v0.10.0

**新增**

- 八个构建目标均改用 Minecraft 当前 LWJGL 提供的 OpenGL 函数，覆盖 Windows、Linux、macOS 和 Android 的 x64 与 ARM64。

**性能**

- 减少 Skija 保存纹理绑定时的临时分配，并为兼容驱动提供可选的索引查询和批量采样器恢复。

----

**Added**

- Skija now resolves OpenGL through Minecraft's active LWJGL provider across all eight targets on Windows, Linux, macOS, and Android x64 and ARM64.

**Performance**

- Reduced temporary allocations when Skija saves texture bindings and added optional indexed queries and batched sampler restoration on supported drivers.

## v0.9.0

**新增**

- 新增 `MotionTimeline`，支持命名时间点、顺序和并行属性轨道，以及暂停、跳转和从当前位置反向播放。
- 新增 `MotionGroup`，以同一时钟协调多属性过渡，支持分别使用补间和弹簧，并在重新设定弹簧目标时保留速度。
- 新增 `LayoutTree.withStyles`，让样式动画参与 Yoga 重排，并将同帧布局用于绘制和命中检测。
- 居中弹窗和右侧模态可在退场中原位反开，保持背景输入隔离，并在实际移除后触发关闭回调。

**修复**

- 修复 `Transition` 在相反的极端浮点端点间插值时溢出的问题。

----

**Added**

- Added `MotionTimeline` with named positions, sequential and parallel property tracks, pause, seek, and reversal from the current position.
- Added `MotionGroup` to coordinate tween and spring properties on one clock while retaining spring velocity on retargeting.
- Added `LayoutTree.withStyles` so animated styles reflow through Yoga and use the same frame for painting and hit testing.
- Centered dialogs and right-side modals can reverse their exit in place, keep background input blocked, and report closure after removal.

**Fixed**

- Fixed overflow in `Transition` interpolation between opposite extreme float values.

## v0.8.4

- 识别启动器通过系统版本或环境变量报告的 Android，并按 JVM 架构下载对应的 Skija。
- 修复失效的 Skija 目录阻断桌面和 Android 客户端原生库准备的问题。
- 在启动日志中记录后台原生库准备的平台和完成状态。

----

- Recognize Android from launcher-reported OS versions or environment variables and download Skija for the JVM architecture.
- Fix missing Skija files in configured directories blocking native preparation on desktop and Android clients.
- Log the platform and completion of background native preparation at startup.

## v0.8.3

**修复**

- 修复 Forge 和 NeoForge 专用服务端在扫描 Yoga 依赖时因缺少客户端 LWJGL 模块而退出。

**性能**

- Fabric 26.2 和 26.3 的 Vulkan GUI 支持共享宿主颜色拷贝，将兼容的模糊层与界面层合并提交。
- Vulkan GUI 增加可选的限区绘制和墨迹留存，原版合成前继续核对纹理归还。
- OpenGL 渲染桥增加可选的索引式纹理绑定查询和桥接阶段诊断。

----

**Fixed**

- Fixed a Forge and NeoForge dedicated-server crash while resolving Yoga with no client LWJGL module.

**Performance**

- Vulkan GUIs on Fabric 26.2 and 26.3 can share a host color copy and submit compatible blur and UI layers together.
- Vulkan GUIs can opt in to bounded draws and retained ink, with texture ownership checked before vanilla composition.
- Added optional indexed texture binding queries and phase diagnostics to the OpenGL bridge.

## v0.8.2

**新增**

- Android x64 和 ARM64 客户端按 JVM 架构从 Maven 镜像或 Maven Central 下载 Skija，校验后复用本地缓存。
- 安装 JAR 内置与各 Minecraft 目标配套的 Android Yoga 原生库。
- 新增 Fabric 1.20.1 安装包。

**更改**

- 模组列表简介改用通俗文字说明库提供的绘制、布局和动画功能。

**性能**

- 缩小 OpenGL 背景模糊的状态快照，并减少 Skija 绘制前后的重复状态操作。
- 将帧内物品图标的纹理采样合并到帧尾提交。
- 相同的 Yoga 布局直接复用快照，重排时只更新发生变化的有效边距。

----

**Added**

- Android x64 and ARM64 clients download Skija for their JVM from a Maven mirror or Maven Central and reuse the verified local copy.
- Installation JARs bundle Android Yoga natives matching each Minecraft target.
- Added an installation JAR for Fabric 1.20.1.

**Changed**

- Updated the mod list summary to explain the library’s drawing, layout, and animation features in plain language.

**Performance**

- Reduced the OpenGL state saved for backdrop blur and removed redundant state operations around Skija drawing.
- Batched texture sampling for borrowed item icons into the frame-end submission.
- Reused unchanged Yoga layout snapshots and updated margins only when their effective values changed.

## v0.8.1

**新增**

- 前端契约可登记受管 UI 素材目录，源码与成品检查会识别未审定、已改动或漏装的项目素材。
- 前端契约文档补充审定调色板和生产 Skija 绘制回归的接入方法。

**修复**

- 前端场景检查会验证入口来自已审定的测试输出，并拒绝运行类路径上的同名入口。
- 前端场景回放优先加载生产绘制类，防止测试同名类遮蔽实际实现。

----

**Added**

- Frontend contracts can register managed UI resource directories so source and artifact checks detect unreviewed, modified or missing project assets.
- Documented how to use a reviewed palette and test the production Skija painter.

**Fixed**

- Frontend scene checks verify that the entry point comes from the reviewed test output and reject duplicate entry classes on the runtime classpath.
- Scene replays load production painters first so same-named test classes cannot mask the actual implementation.

## v0.8.0

**新增**

- 提供十套可选 Preview 主题，带面板、卡片、胶囊、描边及玻璃材质颜色
- 提供可中断的 240 ms 切页动效和滚动边缘渐隐，示例设置页可切换主题和动效

**修复**

- 修复过期票据重复转交同一资源时提前关闭当前缓存对象的问题
- 修复 Windows 上 Forge 1.20.1 首次使用布局时无法读取内置 Yoga DLL 的问题

**更改**

- 网格和表格支持宿主自定义皮肤，保留原有默认样式和 API
- 前端契约支持稳定语义代际和类型化兼容错误，并保留对已发布的 0.6.0 与 0.7.0 旧绑定的支持
- 发布七模块 Maven ZIP 与校验文件，其中三端主 JAR 与安装附件一致

**性能**

- 三端物品图标可以通过专用纹理借用接口减少 OpenGL 状态查询，通用渲染回调继续完整保护宿主状态

**Fabric 补发**

- 增补 Fabric 1.21.11、26.1.2、26.2 和 26.3 安装包。
- 适配 26.2 与 26.3 的原版 Vulkan 和 26.3 的 SDL3。

----

**Added**

- Added ten opt-in Preview themes with panel, card, capsule, outline and glass material colors
- Added interruptible 240 ms page transitions and scroll edge fading, with theme and motion choices in the settings example

**Fixed**

- Fixed stale duplicate transfers closing a resource still retained in the current cache
- Fixed Forge 1.20.1 failing to read the bundled Yoga DLL on first use of layout on Windows

**Changed**

- Grids and tables support host-defined skins and retain the shipped defaults and APIs
- Frontend contracts support a stable interpreter epoch and typed compatibility errors while retaining support for the published 0.6.0 and 0.7.0 legacy bindings
- The release includes a seven-module Maven ZIP and checksum, with platform JARs identical to the installation assets

**Performance**

- Added a dedicated borrowed-texture path for item icons on all three loaders, with full host-state protection retained for general rendering callbacks

**Fabric distribution update**

- Added installation JARs for Fabric 1.21.11, 26.1.2, 26.2, and 26.3.
- Adapted to vanilla Vulkan on 26.2 and 26.3 and SDL3 on 26.3.

## v0.7.1

**修复**

- 修复 Forge 1.20.1 在 Windows 上初次使用 Yoga 布局时找不到内置 DLL 的问题。
- 修复 AtomChat 0.9.2 等使用公开 0.6.0 契约的宿主在库升级后被拒绝加载的问题。
- 修复前端检查器在配置或构建绑定新增键时无法输出设计差异的问题。

**更改**

- 新的前端契约绑定稳定的解释器语义代际，继续支持公开 0.6.0 和 0.7.0 的旧绑定。
- 兼容性异常提供可编程的原因，完整构建指纹仍可用于诊断。
- 原生依赖与离线 ZIP 沿用 0.7.0。

----

**Fixed**

- Fixed Forge 1.20.1 failing to locate the bundled DLL on first use of Yoga layout on Windows.
- Fixed contract loading after a library upgrade for hosts such as AtomChat 0.9.2 that use the public 0.6.0 contract binding.
- Restored checker diagnostics when new configuration or build-binding keys appear.

**Changed**

- New frontend contracts use a stable interpreter epoch and continue to support legacy bindings from the public 0.6.0 and 0.7.0 builds.
- Compatibility exceptions expose a machine-readable reason, and the full build fingerprint remains available for diagnostics.
- Native dependencies and offline ZIPs are reused from 0.7.0.

## v0.7.0

**新增**

- macOS 与 Linux 的 x64、ARM64 客户端可从阿里云 Maven 镜像或 Maven Central 准备对应的 Skija 和 Yoga。
- 支持原生库校验缓存、离线 ZIP 导入、Minecraft 原版恢复界面及供宿主查询的准备状态。

----

**Added**

- macOS and Linux x64 and ARM64 clients can prepare the matching Skija and Yoga from the Aliyun Maven mirror or Maven Central.
- Added a verified native cache, offline ZIP import, a vanilla Minecraft recovery screen and preparation status for host mods.

## v0.6.0

**新增**

- 新增前端契约及 Gradle 检查器，可对照独立审定版本校验组件、实现依赖、资源、交互和声音。
- 严格页面支持嵌套分组、独立滚动与折叠、数值编辑及命名反馈音。
- 新增显式宿主样式和波纹回调入口，可在底层绘制中隔离外观与反馈。

**更改**

- 弃用隐式全局外观与波纹入口，保留现有宿主的二进制兼容和原有共享语义。

**说明**

- 与 AtomChat 0.9.1 候选配对验收历史设置和服务端托管，NeoForge 实机确认反馈音正常且与 Module Shop 共存时主题隔离。
- 分发包包括 Minecraft 1.20.1 Forge、1.21.1 Fabric 和 NeoForge 的 JAR，以及开发者用的本地 Maven ZIP。

----

**Added**

- Added frontend contracts and a Gradle checker for comparing components, implementation dependencies, resources, interactions and sound against an independently reviewed revision.
- Strict pages support nested groups, independent scrolling and folding, numeric editing and named feedback sounds.
- Added explicit host styling and ripple callbacks for isolated appearance and feedback in low-level drawing.

**Changed**

- Deprecated implicit global appearance and ripple entries while preserving binary compatibility and their shared semantics.

**Notes**

- Tested the paired AtomChat 0.9.1 candidate's history settings and server hosting in NeoForge, including feedback sounds and theme isolation alongside Module Shop.
- Distributed Minecraft 1.20.1 Forge and 1.21.1 Fabric and NeoForge JARs, plus a local Maven ZIP for developers.

## v0.5.0

**新增**

- 新增按窗口隔离的外观会话、主题快照、动效策略与独立预览选择器。
- 新增单行、多行与数值输入，支持字素选区、剪贴板、撤销及无效草稿反馈。
- 新增固定高度的虚拟自适应网格与列表表格，提供稳定条目标识、排序意图和行内动作。
- 新增可中断过渡、页面平移缩放、区域形变、平滑滚动及局部水波反馈。

**更改**

- 设置壳与控件在新会话中共用同帧主题，保留旧全局入口的兼容语义。
- 保留十二个主题 ID，改良典雅配色与玻璃主题的次级文字颜色。
- 补充三端输入适配、隔离会话示例、中英文 README 及鸣谢名单。

----

**Added**

- Added window-local appearance sessions, theme snapshots, motion policies and independent preview choices.
- Added single-line, multiline and numeric editors with grapheme selection, clipboard, undo and invalid-draft feedback.
- Added fixed-height virtual grids and tables with stable item keys, sort intents and inline actions.
- Added interruptible transitions, page slide/zoom, region morphing, smooth scrolling and local ripple feedback.

**Changed**

- New-session settings chrome and controls share one frame theme while legacy global APIs retain their compatibility semantics.
- Retained all twelve theme IDs and refined Elegant and glass secondary colours.
- Added platform input adapters, isolated-session examples, English/Chinese READMEs and an acknowledgement table.

## v0.4.0

**性能**

- 为 Skija 专用绘制路径提供精简的 GL 状态快照，每帧原生状态查询由约 854 次降至约 495 次。

**新增**

- GL 状态快照的 JFR 事件增加原生调用计数与瘦身边界标记。

**配置**

- 新增 `-Datomlib.glscope.slim=false`，回退到完整快照边界。
- 新增 `-Datomlib.glscope.verify=true`，校验被省略的状态族。

----

**Performance**

- Added a slim GL state snapshot for the Skija-only drawing path, cutting native state queries from about 854 to about 495 per frame.

**Added**

- The GL state snapshot JFR event now reports native call counts and the slim boundary flag.

**Config**

- Added `-Datomlib.glscope.slim=false` to fall back to the full snapshot boundary.
- Added `-Datomlib.glscope.verify=true` to verify the omitted state families.
