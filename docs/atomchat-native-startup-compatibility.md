# AtomChat Preview.r3 跨平台启动问题

2026-12-08。报告组合为 Minecraft 1.21.1、NeoForge 21.1.268、AtomChat 1.0.0-Preview.r3 和 AtomLib 0.8.3，运行于 Zalith Launcher 2 的 Android ARM64 JVM。日志显示 JVM 报告 `Linux / aarch64`，系统版本为 `Android-17`。

## AtomChat 待修

1. AtomChat 客户端构造阶段的 `AtomLibDependencyCheck.validate` 仍硬编码 Windows 白名单。桌面 Linux、macOS 和 Android 都会被拒绝，即使对应的原生库已经准备好。 [平台检查源码](https://github.com/NoWordz/AtomChat-Mod/blob/52f005ab/shared/src/main/java/com/atom/chat/compat/AtomLibDependencyCheck.java#L105-L109)
2. NeoForge 的 `ChatHudMixin` 在 Minecraft 创建 `ChatComponent` 时直接创建 `ChatHudRenderer`。此时静态阴影字段触发 Skija 的 `ImageFilter` 初始化，早于 AtomLib 的原生库准备完成。此次崩溃报错为 `Library file libskija.so not found in io/github/humbleui/skija/linux/arm64/`。类初始化一旦失败，同一 JVM 内再次使用该类会失败。 [HUD Mixin](https://github.com/NoWordz/AtomChat-Mod/blob/52f005ab/platforms/1.21.1-neoforge/src/main/java/com/atom/chat/mixin/ChatHudMixin.java#L79) · [HUD 静态字段](https://github.com/NoWordz/AtomChat-Mod/blob/52f005ab/shared/src/main/java/com/atom/chat/render/ChatHudRenderer.java#L142-L145)

AtomLib 0.8.4 修复了 Android 平台识别和失效 Skija 路径阻断下载的问题。AtomChat Preview.r3 的两个启动问题仍待修，单独更新 AtomLib 无法使该组合通过 Android 启动。

## 后续验收

- AtomChat 按安装版本和所需 API 检查 AtomLib，客户端使用 `NativePreparation.status()` 判断原生库能否使用。原生库准备中或失败时，Minecraft 可到达主菜单，聊天继续走原版路径。原生库就绪后，AtomChat 才创建 HUD 和使用 Skija 的对象。
- 使用配套修改后的 AtomChat，在 Android ARM64、NeoForge 1.21.1 的冷缓存环境复测。记录启动器、Java、渲染器、内存页大小、所选平台以及 Skija 和 Yoga 的加载结果。
- 在桌面 Linux 或 macOS 验证断网、重新下载和导入 ZIP 后的同进程恢复。AtomLib 0.8.4 已用 WSL 上的独立 Fabric 1.21.1 客户端验证两个下载源均失败时可进入主菜单，离线导入正确 ZIP 后两份库成功加载并自动退回主菜单。这项验收还需覆盖配套的 AtomChat HUD。

当前上游 Android ARM64 Skija 按 4 KiB 对齐，关闭兼容模式的 16 KiB 设备仍有加载限制。
