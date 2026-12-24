# Release Notes

## v0.11.6

- 针对部分使用 MobileGlues 2.0.1·Dev1 和 ANGLE 的 Mali-G76 设备，加入进入世界时可能崩溃的兼容处理。

----

- Added a workaround for a possible crash when entering a world on some Mali-G76 devices running MobileGlues 2.0.1·Dev1 with ANGLE.

## v0.11.5

- Windows、Linux、macOS 和 Android 改用官方 Skija 0.143.18，安装包不再依赖 MCGL 补丁库。
- Android 使用启动器指定的图形库时，AtomLib 只调整自己加载的 Skija，保留其他模组已接管的图形接口。
- Skija 优先从阿里云下载，依次回退到 Maven Central 和 HumbleUI GitHub，Android 离线导入请使用对应架构的官方 JAR。

----

- Windows, Linux, macOS and Android now use official Skija 0.143.18 without the MCGL patch.
- On Android, AtomLib routes only its own Skija library through the launcher and preserves graphics interfaces owned by other mods.
- Skija downloads try Aliyun, Maven Central and then HumbleUI GitHub. For offline Android installs, import the official JAR for your architecture.

## v0.11.4

- Android、macOS 和 Linux 优先从镜像下载原生库。下载失败可在主菜单「AtomLib 原生库」重试，或导入 Android 原生 JAR、桌面离线 ZIP。Windows 解压失败可导入同版安装 JAR。
- 复用其他模组已加载的 Skija。优先使用 Minecraft 的 OpenGL 接口，缺少解析器或接口不受支持时才尝试 Skija 默认的系统 OpenGL 接口。

----

- Android, macOS and Linux try mirrors before the original native download. Retry from **AtomLib native libraries** or import the Android native JAR or desktop ZIP. Windows can recover from an intact installation JAR of the same version.
- Reuse Skija loaded by another mod. Prefer Minecraft's OpenGL interface and try Skija's system GL only when the resolver is unavailable or the interface is unsupported.

## v0.11.3

- 修复 Zalith Launcher 2.9.3 上 Forge 1.20.1 的 AtomLib 界面初始化错误。Minecraft 1.20.1 的 Forge 和 Fabric 安装包统一使用 Yoga 3.3.3。
- 原生库准备完成后才初始化 Skija。Minecraft 的 OpenGL 绘制使用当前上下文的函数解析器。

----

- Fixed AtomLib UI initialization on Forge 1.20.1 with Zalith Launcher 2.9.3. Both Minecraft 1.20.1 distributions now bundle Yoga 3.3.3.
- Initialize Skija after native preparation. Minecraft OpenGL rendering uses the current context's function resolver.

## v0.11.2

- 修复部分旧版 Intel 显卡驱动上打开 Module-Shop 等界面时的崩溃。

----

- Fixed a crash when opening screens such as Module-Shop on some older Intel graphics drivers.

## v0.11.0

- 开发期性能面板可分项查看缓存、重画、纹理借用和合成。八端独立模板演示持续动画，示例按键仅随模板提供。
- 新页面可以复用未变化的区域，同时保留模组自己的绘制方式。开发者可在构建前查看接入指南。
- 模组可通过共享渲染桥使用独立离屏目标，并在 GPU 上复用不变的界面内容。
- 支持在 Skija 画布或局部 GLSL 合成中使用缓存图层。已有模组可继续使用原绘制接口。
- 开发者可以在启动前检查共享桥接入，并按宿主查看绘制耗时。控件族群新增滑块和分段选择。
- 新增宿主独立的 UI 与动效族群、响应式布局、材质原语和按输入复用的前景缓存。

----

- The offline development panel breaks down cache preparation, redraw, texture borrowing and composition. Optional starters for all eight targets demonstrate continuous motion and own their demo key.
- Pages can reuse unchanged regions alongside custom drawing. Developers can read the integration guide before building.
- Mods can share the rendering bridge, draw to separate offscreen targets and reuse unchanged interface content on the GPU.
- Cached layers support both Skija drawing and local GLSL composition. Existing mods can keep using the previous drawing API.
- Developers can check bridge usage before launch and inspect drawing time by host. Control families now support sliders and segmented choices.
- Added host-scoped UI and motion families, responsive layouts, surface materials and foreground caching by input value.

## v0.10.0-hotfix

- 修复 AtomLib 与 AtomSound 等使用 Skija 0.143.18 的模组同装时的启动冲突。
- 直接替换原 AtomLib 安装包即可，原有原生库下载和桌面离线包继续可用。

----

- Fixed a startup conflict when AtomLib is installed alongside AtomSound or other mods using Skija 0.143.18.
- Replace the existing AtomLib JAR. Existing native downloads and desktop offline bundles remain compatible.

## v0.10.0

- 减少 Skija 每次绘制保存 GL 状态时的临时分配，并为兼容驱动提供可选的索引查询和批量采样器恢复。
- Skija 默认使用 Minecraft 当前 LWJGL 的 OpenGL 函数，Windows、Linux、macOS 和 Android 用户直接更新即可。

----

- Reduced temporary allocations when Skija saves GL state for each draw and added optional indexed queries and batched sampler restoration on supported drivers.
- Skija now uses Minecraft's active LWJGL OpenGL functions by default on Windows, Linux, macOS, and Android.

## v0.9.0

- 模组可用时间轴编排界面动效，并从当前位置暂停、跳转或反向播放。
- 多个界面属性可一起过渡，布局动画会同步更新绘制和点击区域。
- 居中弹窗和右侧模态支持退场中反开，关闭过程继续拦截背景操作。
- 修复动画在两个极端数值之间过渡时的溢出。

----

- Mods can sequence UI animations on a timeline, pause, seek, or reverse from the current position.
- Multiple UI properties can transition together, and animated layouts keep drawing and click targets in sync.
- Centered dialogs and right-side modals can reopen during exit while continuing to block background input.
- Fixed overflow during transitions between extreme values.

## v0.8.4

- 改进 Android 启动器的识别，避免下载桌面 Linux 的原生库。
- 配置的 Skija 目录里缺少库文件时，客户端会使用内置库或自动下载。
- 后台准备原生库时，启动日志会记录所选平台以及准备完成的时间。

----

- Improve Android launcher detection so it selects Android natives.
- If the configured Skija directory lacks the library, use the bundled copy or download it automatically.
- Log the chosen platform and when background native preparation finishes.

## v0.8.3

- 修复 Forge 和 NeoForge 专用服务端扫描 Yoga 依赖时的启动崩溃。
- Minecraft 26.2 和 26.3 的 Vulkan 客户端可合并兼容界面的模糊与绘制提交。
- 为模组提供可选的 Vulkan 限区绘制与墨迹留存，以及 OpenGL 渲染桥诊断。

----

- Fixed a Forge and NeoForge dedicated-server crash during Yoga dependency loading.
- Vulkan clients on Minecraft 26.2 and 26.3 can submit compatible blur and UI layers together.
- Mods can opt in to bounded draws and retained ink on Vulkan, with additional OpenGL bridge diagnostics available.

## v0.8.2

- Android x64 和 ARM64 客户端首次启动时自动下载 Skija，Yoga 随安装 JAR 提供。
- 新增 Fabric 1.20.1 安装包。
- 降低背景模糊、物品图标和界面布局的开销。
- 模组列表简介改用通俗文字介绍 AtomLib。

----

- Android x64 and ARM64 clients download Skija on first launch. The installation JAR includes Yoga.
- Added an installation JAR for Fabric 1.20.1.
- Reduced overhead for backdrop blur, item icons, and interface layout.
- Rewrote the AtomLib mod list summary in plain language.

## v0.8.1

- 模组开发者可登记受管 UI 素材，让构建检查拦住未经审定的新增和换图。
- 前端画面回归现在会校验场景入口，并优先加载游戏实际使用的绘制代码。

----

- Mod developers can register managed UI assets so builds catch unreviewed additions and replacements.
- Frontend visual regression checks now verify the scene entry point and give the game's production painter priority.

## v0.8.0

**新增**

- 新增十套可选 Preview 主题、可中断的 240 ms 切页动效和滚动边缘渐隐，可在离屏设置页示例中预览

**修复**

- 修复缓存资源被提前关闭的问题
- 修复 Windows 上 Forge 1.20.1 首次使用 Yoga 布局时读取内置 DLL 的问题

**更改**

- 网格和表格支持自定义皮肤，前端契约继续支持已发布的旧绑定
- 三端物品图标可通过专用纹理借用接口减少 OpenGL 状态查询

**说明**

- 请选择 Forge 1.20.1、Fabric 1.21.1 或 NeoForge 1.21.1 的安装 JAR；macOS 和 Linux 可按系统和架构选用桌面原生库离线 ZIP
- 七模块 Maven ZIP 供模组开发使用，内含与安装附件一致的三端主 JAR

**Fabric 补发**

- 选择与 Minecraft 匹配的 1.21.11、26.1.2、26.2 或 26.3 Fabric 安装包。26.x 需要 Java 25。

----

**Added**

- Added ten opt-in Preview themes, interruptible 240 ms page transitions and scroll edge fading, all available in the offscreen settings example

**Fixed**

- Fixed cached resources being closed prematurely
- Fixed loading the bundled DLL on first use of Yoga layout on Windows with Forge 1.20.1

**Changed**

- Grids and tables support custom skins, and frontend contracts remain compatible with published legacy bindings
- The dedicated borrowed-texture path reduces OpenGL state queries for item icons across all three loaders

**Notes**

- Choose the installation JAR for Forge 1.20.1, Fabric 1.21.1 or NeoForge 1.21.1, and use the matching offline native ZIP if needed on macOS or Linux
- The seven-module Maven ZIP is for mod development and contains the same platform JARs as the installation assets

**Fabric distribution update**

- Choose the Fabric JAR for Minecraft 1.21.11, 26.1.2, 26.2, or 26.3. Minecraft 26.x requires Java 25.

## v0.7.1

- 修复 Forge 1.20.1 在 Windows 上打开使用 Yoga 布局的界面时崩溃的问题。
- 修复库升级后 AtomChat 0.9.2 设置契约无法加载的问题。
- 新的前端契约使用稳定语义代际，继续支持公开 0.6.0 和 0.7.0 的旧绑定。
- 前端检查器修复新增配置键时报错，并为宿主提供类型化的运行期兼容诊断。
- 原生库继续使用 0.7.0 的下载源与离线 ZIP。

----

- Fixed a crash when a screen first uses Yoga layout on Windows with Forge 1.20.1.
- Fixed loading the AtomChat 0.9.2 settings contract after upgrading the library.
- New frontend contracts use a stable interpreter epoch and retain support for the public 0.6.0 and 0.7.0 bindings.
- Fixed checker diagnostics for new configuration keys and added a typed runtime compatibility error for hosts.
- Native libraries continue to use the 0.7.0 download sources and offline ZIPs.

## v0.7.0

- macOS 与 glibc Linux 客户端首次启动会在后台下载当前 JVM 架构对应的原生库，支持 x64 和 ARM64，缓存可离线复用。
- 下载失败时，从主菜单打开 **AtomLib 原生库** 重试，或导入对应系统和架构的离线 ZIP。
- Windows x64 和 ARM64 继续使用 JAR 内置原生库。
- 请选择 Minecraft 1.20.1 Forge 或 1.21.1 Fabric、NeoForge 对应的安装 JAR。Maven ZIP 供模组开发使用。
- 本次发布覆盖桌面端，Android 自动下载仍在开发中。

----

- On macOS and glibc Linux, the first client start downloads the native libraries for the running x64 or ARM64 JVM in the background and caches them for offline use.
- If the download fails, open **AtomLib native libraries** from the title screen to retry or import the ZIP for your OS and architecture.
- Windows x64 and ARM64 continue to use the native libraries bundled in the JAR.
- Install the JAR for Minecraft 1.20.1 Forge or 1.21.1 Fabric or NeoForge. The Maven ZIP is for mod developers.
- This release covers desktop clients. Automatic downloads on Android are still in development.

## v0.6.0

**新增**

- 新增前端契约检查，让开发者按已审定的设计验证界面、交互和反馈音。
- 严格页面支持嵌套分组、独立滚动与折叠、数值编辑及反馈音。
- 新增显式主题和波纹入口，采用新入口的宿主可与旧模组隔离外观和点击反馈。

**说明**

- 旧全局入口仍可运行，两个继续使用全局入口的宿主仍共享状态。
- 在 NeoForge 中配对验收了 AtomChat 0.9.1 候选的历史设置、服务端托管、反馈音及与 Module Shop 共存的主题隔离。
- 请选择 Minecraft 1.20.1 Forge 或 1.21.1 Fabric、NeoForge 对应的 JAR，Maven ZIP 供开发者使用。

----

**Added**

- Added frontend contract checks so developers can verify screens, interactions and feedback sounds against a reviewed design.
- Strict pages support nested groups, independent scrolling and folding, numeric editing and sound feedback.
- Explicit theme and ripple APIs let adopting hosts keep their appearance and click feedback separate from legacy mods.

**Notes**

- The legacy global APIs remain compatible, and hosts that both use them still share state.
- Tested the paired AtomChat 0.9.1 candidate on NeoForge, including history settings, server hosting, feedback sounds and theme isolation alongside Module Shop.
- Download the JAR for Minecraft 1.20.1 Forge or 1.21.1 Fabric or NeoForge. The Maven ZIP is for mod developers.

## v0.5.0

**新增**

- 新界面可独立选择和预览主题、动效，多个宿主与窗口之间互不覆盖。
- 提供单行、多行、数值输入，以及可视区域网格、列表表格和行内操作。
- 提供平滑滚动、控件反馈、页面过渡与区域形变工具。

**更改**

- 保留十二个主题 ID，改良典雅与玻璃配色，并补充接入示例、中英文 README 和鸣谢表。

**说明**

- 安装包分别对应 Minecraft 1.20.1 Forge、1.21.1 Fabric 和 1.21.1 NeoForge。
- 宿主需采用新会话入口获得隔离；旧全局主题调用保留原有语义。
- 游戏内中文输入法提交、视觉与长期 GPU 生命周期仍待实机验证。

----

**Added**

- New screens can independently choose and preview themes and motion across hosts and windows.
- Added single-line, multiline and numeric inputs, virtual grids/tables and inline actions.
- Added smooth scrolling, control feedback, page transitions and region morph tools.

**Changed**

- Retained twelve theme IDs, refined Elegant and glass colours, and added integration examples, English/Chinese READMEs and acknowledgements.

**Notes**

- Installation JARs target Minecraft 1.20.1 Forge, 1.21.1 Fabric and 1.21.1 NeoForge respectively.
- Hosts must use the new session entry for isolation; legacy global theme calls retain their original semantics.
- In-game Chinese IME submission, appearance and long-running GPU lifecycle still require game validation.

## v0.4.0

**性能**

- Skija 绘制路径改用精简的 GL 状态快照，降低每帧状态查询开销。

**配置**

- 可用 `-Datomlib.glscope.slim=false` 回退到完整快照边界。
- 可用 `-Datomlib.glscope.verify=true` 校验被省略的状态族。

----

**Performance**

- The Skija drawing path now uses a slim GL state snapshot, reducing per-frame state queries.

**Config**

- Use `-Datomlib.glscope.slim=false` to fall back to the full snapshot boundary.
- Use `-Datomlib.glscope.verify=true` to verify omitted state families.
