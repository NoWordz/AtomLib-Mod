# Yoga 在 Forge 系加载器的启动审计

2026-12-08。收到整合包在启动阶段因缺少 `org.lwjgl` 退出的报告。报告没有原始启动日志，实际一侧及整合包冲突仍无法从转述确定。

## 原因与生产包对照

AtomLib 0.8.2 的 Forge 和 NeoForge 安装包通过 Jar-in-Jar 注册了原版 Yoga Java 绑定。它的多版本模块描述符强制要求 `org.lwjgl`。专用服务端没有客户端的 LWJGL 模块，而模块层解析早于 AtomLib 入口的客户端分支。供客户端调用的 API 原样存在于服务端安全的自动模块，由 Forge 系现有的 Jar-in-Jar 选择机制加载。

| Minecraft | 加载器 | 0.8.2 内层登记和风险 | 0.8.3 路径 |
| --- | --- | --- | --- |
| 1.20.1 | Fabric | Yoga 3.3.1，多版本描述符从 Java 9 起，Fabric 嵌套加载 | 沿用 Fabric 嵌套加载 |
| 1.20.1 | Forge | Yoga 3.3.1，多版本描述符从 Java 9 起，缺少 LWJGL 时模块解析失败 | 注册为自动库模块 |
| 1.21.1 | Fabric | Yoga 3.3.3，多版本描述符从 Java 9 起，Fabric 嵌套加载 | 沿用 Fabric 嵌套加载 |
| 1.21.1 | NeoForge | Yoga 3.3.3，多版本描述符从 Java 9 起，缺少 LWJGL 时模块解析失败 | 注册为自动库模块 |
| 1.21.11 | Fabric | Yoga 3.3.3，多版本描述符从 Java 9 起，Fabric 嵌套加载 | 沿用 Fabric 嵌套加载 |
| 26.1.2 | Fabric | Yoga 3.4.1，多版本描述符从 Java 11 起，Fabric 嵌套加载 | 沿用 Fabric 嵌套加载 |
| 26.2 | Fabric | Yoga 3.4.1，多版本描述符从 Java 11 起，Fabric 嵌套加载 | 沿用 Fabric 嵌套加载 |
| 26.3 | Fabric | Yoga 3.4.3，多版本描述符从 Java 11 起，Fabric 嵌套加载 | 沿用 Fabric 嵌套加载 |

对照使用曾分发到 CurseForge 的八份 0.8.2 安装件。NeoForge 21.1.235 的生产专用服务端用旧包复现 `Module org.lwjgl not found, required by org.lwjgl.yoga`。新包单装和配 AtomChat r3 均通过该阶段，并到达原版 EULA 检查。Forge 47.4.10 同样在生产专用服务端完成了旧包复现、新包单装和配套验证。Java 17 Forge 与 Java 21 NeoForge 的模块图对照均确认旧包缺少核心时失败，新包在有或没有核心模块时都能解析。Yoga 绑定的有效类与资源和旧包逐字节一致。验证范围为启动与模块加载，未覆盖举报者整合包的全部第三方组合。

`tools/test_verify_artifacts.py` 包含 Forge 和 NeoForge 两个回归分支，重新引入 Yoga 模块描述符时拒绝归档。本地记录在 `build/yoga-loader-audit/`，包括两个成品校验日志、旧／新模块图和两种加载器的服务端日志。
