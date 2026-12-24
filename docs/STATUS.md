# AtomLib status

## 2026-12-24 · 0.11.6 MobileGlues 兼容处理

[GitHub v0.11.6](https://github.com/NoWordz/AtomLib-Mod/releases/tag/v0.11.6) 已发布，标签指向 b05c90a。[构建和测试](https://github.com/NoWordz/AtomLib-Mod/actions/runs/51517729750) 21/21 通过（macOS ARM 官方 GL 任务因运行机器不足取消，单项重跑通过）。[发版工作流](https://github.com/NoWordz/AtomLib-Mod/actions/runs/51520122300) 生成的 28 个附件均可匿名访问。

[CurseForge](https://www.curseforge.com/minecraft/mc-mods/atomlib/files/all) 八个安装包均已公开，文件 ID 为 10568210–10568217。[提交回执](https://github.com/NoWordz/AtomChat-Mod/actions/runs/51520608177)的 SHA-256 与 GitHub、CI 安装包一致，版本和加载器已核对。

八端安装包版本及五份原生清单已同步。仅当 GL_VERSION 和 GL_RENDERER 与反馈日志完全一致时，FULL 与 SKIA 同步跳过矩形纹理查询及绑定。保留其他目标、采样器和原生 Vulkan 分流，不依赖额外模组。

Windows 隐藏窗口 GL：八端合计 1332 项通过，零失败，8 项可选的上下文计时未启用。新增 48 项通过，26.2、26.3 成品 JAR 均通过 Vulkan 离屏像素检查。尚缺原机崩溃栈及同配置进世界、聊天、切换世界和退出复测，未确认原机矩形纹理状态安全性。

## 2026-12-23 · 0.11.5 已发布

[GitHub v0.11.5](https://github.com/NoWordz/AtomLib-Mod/releases/tag/v0.11.5) 标签指向 6b595b1。[构建和测试](https://github.com/NoWordz/AtomLib-Mod/actions/runs/50836377404) 21/21 通过，28 个附件可匿名访问。[CurseForge](https://www.curseforge.com/minecraft/mc-mods/atomlib/files/all) 八个安装包均已公开，提交回执的 SHA-256 与 GitHub 一致。

四个平台统一使用官方 Skija 0.143.18，正式构建不再依赖 MCGL 补丁。桌面使用官方 GL 初始化；Android 仅在启动器指定图形库时尝试重定向由 AtomLib 加载的 Skija，保留其他模组已接管的接口。外部下载顺序为阿里云、Maven Central、HumbleUI GitHub。

Android x64 模拟器通过五组共存绘制验证。用户已确认版本可发布，原反馈的 Mali-G76 + MobileGlues ANGLE 组合没有单独的真机复测记录。

## 2026-12-20 · 0.11.4 原生库恢复

八个安装目标保留 0.11.3 的 1.20.1 Yoga 3.3.3 与 Android 冷启动顺序。补齐镜像、重试和离线导入，恢复已加载官方 Skija 的兼容路径。参见[原生库设计约定](wiki/getting-started.md#client-natives)。

本地 Windows x64、WSL Linux x64 已验证绘制和布局；Android 双架构验证下载与导入，断网在隔离环境模拟。Zalith 2.9.3 真机反馈对应 0.11.3 的前置修复，不代表 0.11.4 真机验收。以同提交 Actions 全绿及两站公开文件为发布依据。

## 2026-12-17 · 0.11.0 RC 验收准备

当前主线进入候选验收，冻结新增功能。最近正式版本仍为 v0.10.0-hotfix（14c5c0a）。本次推送不发布版本。后续按[三阶段验收清单](superpowers/plans/2026-12-17-atomlib-011-rc.md)推进。

- 已实现共享桥与宿主隔离、GPU 图层与局部重绘、设计族群、开发期诊断及[八端模板](../templates/README.md)。单装本体不增加快捷键或页面。
- 12 月 17 日八端本地候选通过 470 项公共测试、1,291 项隐藏窗口 GL 测试，跳过 8 项可选微基准。单页模板动画页面中位耗时降低 12.9%。关闭录制时动画帧间隔中位数降低 9.3%，P99 增加 8.1%。首次分配未证实加速。[实机复核与限制](evidence/2026-12-17-layer-view/README.md) · [合批验证](evidence/2026-12-17-bridge-batch/README.md)
- 尚待现役 AC、FF 复杂场景对照、八端游戏兼容性和最终发布审查。既有模板成绩不能外推至所有宿主。

## 2026-12-11 · v0.10.0 跨平台 OpenGL 正式版

- `main` 和 `v0.10.0` 发布提交为 `f3aea99`。在 Windows、Linux、macOS 和 Android 上，OpenGL 默认由 Minecraft 正在使用的 LWJGL 向 Skija 提供函数地址，无需 JVM 参数。Windows 双架构随原安装 JAR 分发，Linux、macOS 和 Android 通过原生库准备流程获取对应架构的文件。八个游戏与加载器安装包各约 28 MB。[GitHub 发行页](https://github.com/NoWordz/AtomLib-Mod/releases/tag/v0.10.0) · [CurseForge 文件](https://www.curseforge.com/minecraft/mc-mods/atomlib/files/all)
- 构建 CI 20/20 通过，GitHub 发布工作流成功，CurseForge 八包均已公开。Windows x64 与 Linux x64 正式包通过离屏像素验证，Android x64 通过模拟器原生加载检查，26.2 和 26.3 成品通过离屏 Vulkan 像素验证。Windows 离屏测试的 OpenGL 上下文初始化中位数由 1.715 ms 降到 0.662 ms。Android 真机渲染和整合包稳态帧时间待验。[构建 CI](https://github.com/NoWordz/AtomLib-Mod/actions/runs/48742500108) · [GitHub 发布](https://github.com/NoWordz/AtomLib-Mod/actions/runs/48746108595) · [CurseForge 提交](https://github.com/NoWordz/AtomChat-Mod/actions/runs/48746832516)
- 最新 Android 崩溃日志实际加载的是 AtomLib 0.9.0。Fabric 1.21.11 进入世界后在 Krypton Wrapper 的 `libng_gl4es.so+0x316f00` 崩溃，旧版 0.8.4 有同一偏移的崩溃记录。确切调用方待查，需保持同一渲染器用正式 v0.10.0 复测。本机八个 PCL2 实例仍使用先前部署的 Windows 实验包。[Fabric 1.21.11 正式包](https://www.curseforge.com/minecraft/mc-mods/atomlib/files/10212575)

## 2026-12-10 · 0.9.0 界面动效与模态

- `v0.9.0` 对应发布提交 `0bcd2d0`。该版在 GitHub 提供八个安装 JAR、十二份桌面原生库离线 ZIP，以及 Maven 构建输入和校验文件。八个安装包与 Maven ZIP 内的对应主件逐一核对一致。 [GitHub 发行页](https://github.com/NoWordz/AtomLib-Mod/releases/tag/v0.9.0) · [Release](https://github.com/NoWordz/AtomLib-Mod/actions/runs/48529459208)
- CurseForge 项目 `1790947` 的八个正式版安装包均已公开，文件名、游戏版本、加载器和客户端标签已核对，匿名下载的 SHA-256 与 GitHub 安装包一致。 [CurseForge 文件](https://www.curseforge.com/minecraft/mc-mods/atomlib/files/all) · [上传工作流](https://github.com/NoWordz/AtomChat-Mod/actions/runs/48532845787)
- 开发者可以用 `MotionTimeline` 编排属性轨道，用 `MotionGroup` 协调多属性过渡，并让样式动画经 Yoga 重排。居中弹窗和右侧模态支持中途反开，退场期间拦截背景输入，实际移除后触发关闭回调。 [接入示例](wiki/sessions.md#motion-and-preview) · [双语版本日志](../CHANGELOG.md#v090)
- Windows 本地 464 项测试、八端打包和独立消费者通过，GitHub Build 12 项全部通过，包含跨平台桌面原生库探针。本轮新增的界面动效尚未在 Minecraft 窗口内实测。 [GitHub Build](https://github.com/NoWordz/AtomLib-Mod/actions/runs/48529383208)

## 2026-12-08 · 0.8.4 跨平台原生库修复

- Android 启动器可按系统版本和环境标记选择 Android 原生库。Skija 的显式目录缺少库文件时，Windows 回退到内置库，其余支持的平台继续使用缓存和下载流程。
- WSL Fabric 1.21.1 实测双下载源失败、错误 ZIP 被拒绝、正确 ZIP 导入并在当前进程加载原生库。Android 两个 ABI 已验证下载和缓存，游戏内 JNI 加载待验。
- AtomChat Preview.r3 仍拒绝非 Windows 客户端，其 HUD Mixin 会在原生库就绪前初始化 Skija。 [兼容性记录与复测项](atomchat-native-startup-compatibility.md)

## 2026-12-08 · 0.8.3 八端已发布

- GitHub 正式版为 `v0.8.3`，发布提交为 `2dc7fc2`。六个 Fabric 目标、Forge 1.20.1 和 NeoForge 1.21.1 的八个安装包全部发布，同时提供离线原生库和 Maven 构建输入。安装包摘要已核对。 [发行页](https://github.com/NoWordz/AtomLib-Mod/releases/tag/v0.8.3) · [Build](https://github.com/NoWordz/AtomLib-Mod/actions/runs/48009580302) · [Release](https://github.com/NoWordz/AtomLib-Mod/actions/runs/48009586784)
- Forge 1.20.1 与 NeoForge 1.21.1 的 0.8.2 安装包会在缺少客户端 LWJGL 的专服上触发 Yoga 模块解析错误。0.8.3 将 Forge 系 Yoga 绑定改为自动模块。两个真实专服均复现旧包故障，并用新包单装或配 AtomChat r3 通过原故障阶段至 EULA 检查。两个新包的 Windows 模块路径均实际调用了 Yoga JNI。六个 Fabric 目标继续沿用原嵌套加载方式。报告者的原整合包和启动侧仍缺原始日志。 [八端审计](yoga-dedicated-server-audit.md)
- 26.2、26.3 的 Vulkan GUI 支持共享宿主颜色拷贝和合并兼容的模糊与界面提交，提供可选限区绘制和墨迹留存。OpenGL 桥提供可选索引式纹理绑定查询及诊断。性能观测限受测路径。 [版本日志](../CHANGELOG.md#v083)
- 本轮发布范围为 GitHub。CurseForge 上次完成公开回读的版本为 0.8.2，共八个安装包。 [CurseForge 文件](https://www.curseforge.com/minecraft/mc-mods/atomlib/files/all)

## 2026-11-30 · Fabric 四目标同版补发

- 在现有 0.8.0 发行页补发 Fabric 1.21.11、26.1.2、26.2 和 26.3 的安装 JAR，并提供单独的 Maven 构建输入 ZIP。新附件的安装 JAR 与 Maven 主件摘要一致。 [安装包与构建输入](https://github.com/NoWordz/AtomLib-Mod/releases/tag/v0.8.0)
- macOS 和 Linux 的 26.1.2 与 26.2 共用 Yoga 3.4.1 离线包，26.3 提供对应 Yoga 3.4.3 的独立离线包。Windows 原生库仍随安装 JAR 提供。

## 2026-11-30 · Fabric 26.3 本地验收通过

- 新平台使用 Java 25、Gradle 9.6.0、Loom 1.17.21、Loader 0.20.1 与 Yoga 3.4.3。GUI 桥迁移到 RenderPearl，ShaderC 输入输出使用显式位置。OpenGL 上下文由 SDL 绑定，Vulkan 继续使用 GPU 纹理与独立快照。原版物品图集采用当前版的显式渲染通道。
- 干净构建的 Maven 主件、发行 JAR 与受测副本摘要一致。340 项公共测试、88 项隐藏 OpenGL、1 项坏着色器回退全部通过。三后端配套实机已验证即时关闭物品图标、设置切页和 SDL3 输入回放。用户通过既有 PCL2 入口完成实体桌面验收，正版公聊和 /msg 签名有配套专服回执。发行 JAR 已镜像到 D 盘平台目录并核对摘要。 [26.3 配套记录](D:/AtomChat-Backups/2026-11-29-fabric-26x-port/26.3-fabric/validation.md)

## 2026-11-30 · Fabric 26.2 本地验收通过

- 26.2 平台使用 Java 25、Gradle 9.5.1、Loom 1.17.21、Loader 0.20.1。初版 OpenGL 适配已编译并打包到本地配套 Maven。在默认 OpenGL 和 Iris + Photon 的真实世界里打开 AtomChat。
- Vulkan GPU 路径使用独立的背景、快照和 Skija 输出纹理。开关面板、同帧原版物品、零 Alpha RGB 及模糊在实际客户端通过。Windows 全屏切换暴露消费者使用旧尺寸 GUI 层，已在 AtomChat 提交该层前检查尺寸，AtomLib 候选包保持同一摘要。 [26.2 证据](D:/AtomChat-Backups/2026-11-29-fabric-26x-port/26.2-fabric/validation.md)
- AtomChat 最终候选搭配同一只 AtomLib JAR 通过真 Vulkan、默认 OpenGL 与 Iris + Photon 的实机对照、双向客户端联测与专服。配套包已镜像到 26.2 本地平台目录和现有 PCL2 测试入口。 [交付](D:/AtomChat-Backups/2026-11-29-fabric-26x-port/26.2-fabric/deployment.json)

## 2026-11-29 · Fabric 26.1.2 本地验收通过

- 新平台使用 Minecraft 官方名称和无重映射 Loom，工具链为 Java 25、Gradle 9.4.0、Loom 1.15.5、Fabric Loader 0.20.1。独立渲染探针使用 Fabric API 0.155.3+26.1.2。公共模块继续产出 Java 17 字节码。
- 原版 GUI 层保留无混合的 RGBA 回传。物品桥在原版 `GuiItemAtlas` 绘制，静态内容可复用，同帧借用由 Skija 绘制回调归还。26.1.2 使用 Yoga 3.4.1，Windows 依赖随包提供，Linux 和 macOS 的离线包单独提供。
- 本地构建、安装包检查与隐藏 OpenGL 回归见当站证据。同一对配套包已复测 Minecraft 普通客户端、实际 Iris + Photon、RGBA 回传和专服。两种客户端均通过 Windows 剪贴板、原生选图、全屏和焦点切换。 [当站证据](D:/AtomChat-Backups/2026-11-29-fabric-26x-port/26.1.2-fabric/atomlib-evidence) · [配套验收](D:/AtomChat-Backups/2026-11-29-fabric-26x-port/26.1.2-fabric/validation.md)

## 2026-11-29 · Fabric 1.21.11 纹理回传

- GUI 分层回传完整的已合成 RGBA。Photon 将世界渲染成 Alpha 为零的像素时，动画里的面板颜色也能交回游戏。青柠主题固定场景六张图与参照零 RGB 像素差，实机使用 Photon 的开场和关闭均完成。340 项公共测试、86 项隐藏 OpenGL 测试及 1 项着色器回退测试通过。 [验收与配套部署](D:/AtomChat-Backups/2026-11-29-fabric-1.21.11-theme-avatar/validation.md)
- 配套 1.21.11 JAR 已交付，用户在整合包复测确认所有主题通过。接下来依序验证 Fabric 26.1.2、26.2、26.3 的画面回传。各版都包含 Iris 兼容验收。

## 2026-11-29 · Fabric 1.21.11 本机测试实例

- 与完整 AtomChat 1.21.11 配套实测。部署的 AtomLib 与已通过 340 项公共测试及 87 项隐藏 GL 和故障回退的 1.21.11 JAR 摘要一致。已读回 D 盘平台和测试实例中的文件。 [部署回执](D:/AtomChat-Backups/2026-11-29-fabric-1.21.11-default-layers-delivery/full-port-deployment.json)
- 视觉与后端已通过本轮约定的实机范围，性能调优按用户要求后置。 [验收](D:/AtomChat-Backups/2026-11-29-fabric-1.21.11-default-layers-delivery/full-port-validation.md)

## 2026-11-29 · Fabric 1.21.11 默认分层配套候选

- 原版静态模型按实际着色器可用的 OpenGL 状态范围保存。图集可以保留旧图块并只更新新出现的静态物品。合格的原版图集在现有 Skija 绘制回调中借用并当帧释放，退出和离场 Picture 持有独立像素。 [隐藏窗口与构建](D:/AtomChat-Backups/2026-11-29-fabric-1.21.11-default-layers-delivery/atomlib-record-build.log)
- 340 项公共测试、86 项隐藏 OpenGL 测试和 1 项故障着色器回退通过。AtomChat 实机核对了实际加载的配套 JAR 和 13 处零像素差检查点。两仓候选已归档，首次即时关闭的整帧性能仍待追平 1.21.1。 [验收报告](D:/AtomChat-Backups/2026-11-29-fabric-1.21.11-default-layers-delivery/validation.md) · [候选回执](D:/AtomChat-Backups/2026-11-29-fabric-1.21.11-default-layers-delivery/candidate-receipt.json)

## 2026-11-29 · Fabric 1.21.11 聊天渲染复测

- 原版物品桥用 vanilla GUI 模型标识复用静态图集，动画、超大和附魔光效物品继续更新。退出录制通过有独立所有权的 Skija 图像保留当前图标。原版分层在当前背景上绘制一次，再以无混合 GUI 提交保留精度。读、写和裁剪状态按各自原状态恢复。
- 配套 AtomChat 实测通过 10 个固定画面检查，分层热开整帧 p95 4.91–5.16 ms。340 项公共测试和 85 项隐藏 OpenGL 测试通过，配套 JAR 已对照运行记录核验。 [最终构建](D:/AtomChat-Backups/2026-11-29-fabric-1.21.11-render-comparison/final-retake-lib-build.log) · [帧时及交付](D:/AtomChat-Backups/2026-11-29-fabric-1.21.11-render-comparison/retake.md)

## 2026-11-29 · Fabric 1.21.11 首轮聊天渲染对比

- 1.21.11 平台支持把 Skija 透明纹理提交到指定游戏 GUI 层，并在真正读取纹理前绘制。独立实机测试对照了遮挡、半透明混合和奇数窗口尺寸。物品桥调用 Minecraft 的原版 GUI 模型绘制，钻石、草方块、固定相位附魔剑及空栈在两个窗口尺寸下与原版像素一致。 [GUI 层验证](D:/AtomChat-Backups/2026-11-29-fabric-1.21.11-render-comparison/layer-probe/host/build/render-probe-launcher.log) · [原版物品验证](D:/AtomChat-Backups/2026-11-29-fabric-1.21.11-render-comparison/item-probe/item-bridge-probe.log)
- 两条接法均运行过 AtomChat 的真实聊天场景。正式合成方案按 AtomChat 的逐像素和整帧对照决定。 [实测对比](D:/AtomChat-Backups/2026-11-29-fabric-1.21.11-render-comparison/comparison.md)

## 2026-11-28 · Fabric 1.21.11 渲染候选

- 本地分支 `codex/fabric-1.21.11` 从发布提交 `752e2049` 开始，入口在 `platforms/1.21.11-fabric`。渲染候选直接借用原版 OpenGL 颜色和深度纹理对应的帧缓冲。发行格式 JAR 随 Fabric API 装入隔离的 Minecraft 客户端。独立探针在原版 GUI 提交之后绘制，随后在窗口后台缓冲读取到 `ff6afbbc`，窗口从 640×360 改到 736×424 后采样一致。
- 340 项公共测试和 84 项隐藏窗口 OpenGL 与故障回退测试通过。用微软雅黑复跑覆盖了随附字体缺字回退用例。探针源码位于独立源集。构建回执及游戏验证日志放在 D 盘。 [构建验证](D:/AtomChat-Backups/2026-11-28-fabric-1.21.11/render/build-final-host-font.log) · [合成探针](D:/AtomChat-Backups/2026-11-28-fabric-1.21.11/render/render-probe-launcher.log)
- 渲染候选完成主窗口画面验证，物品图标与 AtomChat 真实界面层级、输入、资源重载仍待验收。26.1.2、26.2、26.3 已登记路线，后续依序添加平台工程和安装包。 [渲染候选](D:/AtomLib/platforms/1.21.11-fabric/build/libs/atomlib-Fabric-1.21.11-v0.8.0-render-candidate.jar)

## 0.8.0 交付状态

- 发行包含 Forge 1.20.1、Fabric 和 NeoForge 1.21.1 安装 JAR，四份桌面原生库离线包，以及七模块 Maven ZIP 与 SHA-256 校验文件。Maven ZIP 内的三端主 JAR 与安装附件逐字节一致。 [固定 Maven ZIP](https://github.com/NoWordz/AtomLib-Mod/releases/download/v0.8.0/atomlib-input-0.8.0.zip)
- 制品源码为 `b1b09930aacbd9979fc8ef5db89c04dad19842b2`。本版包含 0.7.2 候选的兼容修复、三端专用纹理借用，以及由宿主显式选用的 Preview 主题、滚动渐隐和可中断动效。 [示例页与接入方式](wiki/sessions.md#preview-settings-assets)
- 0.8.0 的 Windows 本地验证覆盖三端安装包、公共四模块、三端各 84 项隐藏窗口 GL 与失败回退检查，以及旧版的 1,971 个公开符号和 36 个默认集合场景。已有隔离实机记录中，NeoForge 首次切页仍出现个别长帧，原因尚未确定。
- 0.7.1 此前以三端配套 JAR 和固定输入发布。 [AtomChat 0.9.5 发行页](https://github.com/NoWordz/AtomChat-Mod/releases/tag/v0.9.5)

## 0.7.2 加固候选历史

- 以可核对公开源码的 0.7.1 快照为基线，保留原工作区 WIP。计划见 [0.7.2 实施计划](superpowers/plans/2026-11-23-v072-hardening.md)。
- 已修复 ResourceScope 旧票据重复转交误关；通用集合改用可扩展皮肤，默认绘制与语义代际保持。
- 0.7.1 公开模块的 1,971 个公开符号无缺失，旧版编译消费者在候选运行，36 个默认集合场景逐像素一致。三端构建、六个隔离加载器消费者、三个纯 Maven 消费者及缺 ICU 负例均通过；408 项公共测试、三端共 243 项隐藏 GL/失败回退检查和 WSL 的 512 次目标切换均通过，无跳过。代码提交 `f0ba6d2` 的 [独立 CI](https://github.com/NoWordz/AtomLib-Mod/actions/runs/45121493361) 最终 12/12 通过；macOS x64 首轮下载超时，单项重跑后通过。
- 不将 CPU、隐藏窗口 GL 或短循环资源检查视作完整游戏、中文输入法组字或长期硬件验收。已有 Linux 偶发闪烁尚未定位，具体结论随验证记录更新。

以下按版本保留历史交付记录；旧阶段中的待办和旧路径不代表当前开发入口。

## 0.7.0 交付状态

- Windows x64 和 ARM64 使用内置原生库。macOS 和 glibc Linux 的 x64 与 ARM64 客户端按 JVM 架构在后台下载 Skija 和 Yoga，校验后支持缓存复用和离线 ZIP 导入。
- 发行附件包括 Forge 1.20.1、Fabric 和 NeoForge 1.21.1 三份安装 JAR、四份桌面离线 ZIP、七模块 Maven ZIP 和校验文件。发行来自 `codex/v070-cross-platform-natives`。
- 2026-11-19 的 CI 在 macOS x64、macOS ARM64、Linux ARM64 和 Windows ARM64 验过三份安装 JAR 的原生库，整轮 12 项通过。覆盖原生加载、Skija 回读和 Yoga 布局。 [Actions](https://github.com/NoWordz/AtomLib-Mod/actions/runs/44515980874)
- WSL Prism 的 Linux x64 Fabric 实例已验证空缓存后台下载、两份原生库的 SHA-256，以及 AtomChat 测试包进存档后的界面和交互。偶发闪烁暂未复现定位。Windows x64 完成原生探针和隐藏窗口 OpenGL 验证，完整游戏验收未记录。
- Android 的两个 ABI 离线候选已归档。OSS 开通后，验收范围为启动器 JVM 下的操作系统及 ABI 识别、正确 ZIP 的自动下载和 SHA-256 校验。
- AtomChat 0.9.1 三端配套已完成本地编译和候选输入校验，Fabric 测试包已在 WSL 运行。正式配对制品待重新审定前端契约。 [实施方案](superpowers/plans/2026-11-19-v070-cross-platform-natives.md)

## 0.6.0 交付状态

0.6.0 于 2026-11-19 发布。同日用户在 NeoForge「心自安然」确认历史设置、服务端托管、反馈音和 Module Shop 共存时的主题隔离均正常。三端 Windows 本地干净检出各通过 140 个零容差场景和全量测试。 [GitHub Release](https://github.com/NoWordz/AtomLib-Mod/releases/tag/v0.6.0) · [验收记录](verification/2026-11-18-frontend-contract-lock-stage-three.md#11-19-windows-分发检查与-neoforge-候选部署)

## 0.6.0 续作

1. 保留旧版宿主的二进制兼容。为低层绘制提供显式主题和反馈入口，AtomChat 的绘制、布局和输入统一读取自己的外观状态。两个仍使用全局兼容 API 的旧宿主可能互相覆盖。
2. 从阶段三继续，复用既有标杆和配对重放工具。完成设置历史页和服务端托管页的容器、编辑、输入、声音和正式生产检查。验证真实入口完整覆盖和预期负例，再生成三端配对候选。 [前端契约交付检查点](verification/2026-11-18-frontend-contract-lock-delivery-checkpoint.md#5-最小剩余工作)
3. 离屏复现已确认 Module-Shop 2.3.0 安装主题后，修复前的共享强调色从 `#4A90E2` 变成了 `#2B4BFF`。NeoForge「心自安然」用于游戏内验证双向主题切换、两页交互和听感。

2026-11-18，用户在「心自安然」确认 Module-Shop 2.3.0 与配对安装的 AtomLib 0.6.0、AtomChat 0.9.1 共存时不再污染迁移后的 AtomChat。旧宿主保留二进制兼容和共享语义，两个未迁移宿主仍可互相覆盖。部署备份与安装哈希已记录。 [兼容边界与复现](verification/2026-11-18-legacy-host-isolation.md)

本轮续作将旧全局状态的读取、隐式 token 和隐式卡片绘制也标为弃用，保留旧字节码及最后写入生效的行为。两个独立旧 JAR 的颜色及波纹串扰可重现，备份 AtomChat 0.6.0 与真实 Module-Shop 同 JVM 的强调色改写也已重现。新宿主用隔离会话或显式参数。见[兼容边界和复现命令](verification/2026-11-18-legacy-host-isolation.md)。

2026-11-19，历史和管理员托管两页的默认 Screen 路由已接严格正文，继续使用原头栏、页签、输入顺序、模态和转场。三端候选各 768 个精确组合成员及 93 个宿主路由，遗留兄弟页面分别登记。两组真实页面软件重放各 224 帧相同。后续补齐 140 份原实现冻结样本，Forge、Fabric、NeoForge 的本地普通 `build check` 在测试专用审定输入下通过实际场景门。剩余正式审定版本、目标 Linux CI、独立审查和实机窗口及听感。 [两页场景与准入记录](verification/2026-11-18-frontend-contract-lock-stage-three.md#11-19-两页实际场景包)

11/18 性能联审的 ResourceScope 保护已进入 0.7.2 候选；原 `codex/atomlib-performance` 的 `5e91ab1` 保留为来源记录。

## 2026-11-18 前端契约锁收口，未完成

用户不再等待继续实施，本轮保存现有成果并停止续作。唯一实施代理已关闭，没有本任务后台检查。这里的提交是本地开发检查点，不是完整 0.6.0、正式发布或可直接交用户使用的成品。

- 已有：族群及角色契约、批准／候选区分、源码与资源／实现依赖检查、严格会话、单位与音效绑定、构建检查器及 Maven 分发。阶段二仅小型完整场景闭合。
- 真实 AtomChat：原有设置历史页和托管页只接入所选路由的 Yoga 行布局；托管开关严格组件已通过单独集成验证，但尚未由真实页面路由调用。
- 核心未完成：分组／容器及完整两页模板、所有编辑／交互／音效的正式绑定、完整场景及生产 CI 门。不能承诺现在设计新页面时所有越界与遗漏都会被拦住。
- 未验收：完整独立审查、指定游戏窗口、设备听感。没有推送、发布、部署或启动游戏。

沿用 11-18 12:29 的 core44 / UI196 / checker61 共301项通过记录；后续相关增量另有三端构建、实际组件测试及 Java17／21 各19项隔离消费者正反例。不是本轮重跑，也不是完整实机认证。源码快照核对与当前任务文件一致；原四处渲染桥 WIP 不纳入本轮提交。

最新候选是七模块 Maven 输入，含三端 Lib JAR，不含按本轮修改重建的 AtomChat 游戏包；整个 ZIP 不能放入 mods。候选、源码快照及验证历史归档在本机 D:/AtomLib-Backups/2026-11-18-fcl-closeout/；原 build 路径清理后需从归档按原路径取回。

历史交接见[交付检查点](verification/2026-11-18-frontend-contract-lock-delivery-checkpoint.md)和[第二版方案](superpowers/plans/2026-11-17-v060-frontend-contract-lock.md)。当前续作从[阶段三记录](verification/2026-11-18-frontend-contract-lock-stage-three.md#11-18-晚间配对验证)接手，继续使用已认可的原设置页参照。

## 已发布 0.5.0 的能力

提供按窗口隔离的外观会话、同帧主题快照、独立动效、预览选择与局部反馈；新增单行/多行/数值编辑、三端输入和剪贴板适配，以及固定高度虚拟网格/表格。宿主负责页面路由、数据、排序执行与持久化。

新会话不读取或安装旧的全局 Design 状态；旧 0.4 公共符号及全局兼容路径保留，旧调用不自动获得隔离。README 和中文 README 均有鸣谢表，列入 ar_zhe / Module Shop 与 Muonium Player。

## 0.5.0 历史本地验证

| 检查 | 结果与范围 |
| --- | --- |
| 公共模块 | core 26、runtime 74、ui 180 项通过，无跳过；最后的列命中改动另跑相关 7 项通过。 |
| 三端分发 | Forge 1.20.1、Fabric/NeoForge 1.21.1 构建与制品检查通过。 |
| 隐藏窗口 GL | 每目标 79 项及着色器失败回退 1 项通过；修正后复跑受影响的 UI/布局用例。 |
| 独立消费者 | 六个隔离 Maven 消费者及三个纯 Maven 目标通过；含会话隔离探针和缺 ICU 的 Paragraph 负控。 |
| 旧 API | 对照 141 个公共模块类的 1207 个公开符号，无缺失；有限的 0.4 编译二进制调用在 0.5 运行通过。 |

上述结果不等于全部宿主或真实游戏运行认证。CI 状态请查看对应提交的 [Actions](https://github.com/NoWordz/AtomLib-Mod/actions)。

## 0.5.0 未覆盖范围

真实游戏中文输入法提交与组字、视觉动效、GUI 缩放、加载器/第三方渲染组合、长期 GPU/原生资源生命周期与 Windows ARM64 仍需实机验证。Linux/macOS 客户端原生依赖未打包；完整 bidi、富文本编辑和可选 Windows 候选窗定位未实现。

测试与发行库不要求改写宿主工程或游戏实例。来源与第三方许可见 [provenance](provenance.md) 和 [NOTICE](../NOTICE)。
