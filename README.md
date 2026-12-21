**简体中文** · [English](README_EN.md)

<p align="center"><img src="assets/branding/logo-original.png" width="120" alt="AtomLib 标志"></p>

<h1 align="center">AtomLib</h1>

<p align="center"><em>为 Minecraft 模组提供界面绘制、布局和动画的客户端库。</em></p>

<p align="center">
  <a href="https://github.com/NoWordz/AtomLib-Mod/releases/latest"><strong>下载</strong></a> ·
  <a href="https://github.com/NoWordz/AtomLib-Mod/wiki/getting-started">开始接入</a> ·
  <a href="https://github.com/NoWordz/AtomLib-Mod/wiki">使用文档</a> ·
  <a href="CHANGELOG.md">更新日志</a>
</p>

**准备接入 0.11.0？** [先选绘制方式](docs/wiki/choosing-atomlib.md) · [标准页面与局部重绘](docs/wiki/page-pipeline.md) · [开发期检查](docs/wiki/render-check.md)

所有 MC 窗口共用平台桥。新页面可以让库处理排版和局部缓存，已有自己的界面框架也可以只借用渲染目标。

[开发期性能面板](docs/wiki/performance-panel.md) · [独立宿主模板](templates/README.md)

单独安装 AtomLib 不新增界面或快捷键。八端模板是可选的独立示例模组，只有安装示例后，O 键才会打开动画演示。性能面板在游戏外读取开发者主动录制的文件。

## 这是什么

AtomLib 是供 Minecraft 客户端模组开发者使用的 UI 库。宿主模组管理自己的界面、状态与生命周期。

## 主要功能

- **布局与绘制**包括 Yoga 布局、Skija 绘制，以及背景模糊和原版物品图标适配。
- **窗口会话**让各窗口独立管理主题、动效和反馈。
- **控件与集合**提供弹窗、文本与数值编辑，以及虚拟网格与表格。
- **集合皮肤**可自定义条目底面、表头和滚动条，现有宿主继续使用原有外观。
- **宿主接入**从第一屏开始使用共享桥。0.11.0 候选提供[构建检查与性能定位](docs/wiki/render-check.md)。
- **前端契约**支持使用 Gradle 校验已审定的界面设计、交互和反馈。

## 兼容性

| Minecraft | 加载器 | Java | 安装侧 | 必需前置 |
| --- | --- | --- | --- | --- |
| 26.3 | Fabric Loader 0.19.3+ | 25 | 客户端 | — |
| 26.2 | Fabric Loader 0.18.4+ | 25 | 客户端 | — |
| 26.1.2 | Fabric Loader 0.18.4+ | 25 | 客户端 | — |
| 1.21.11 | Fabric Loader 0.17.3+ | 21 | 客户端 | — |
| 1.21.1 | Fabric Loader 0.16.9+ | 21 | 客户端 | — |
| 1.21.1 | NeoForge 21.1+ | 21 | 客户端 | — |
| 1.20.1 | Fabric Loader 0.16.9+ | 17 | 客户端 | — |
| 1.20.1 | Forge 47+ | 17 | 客户端 | — |

表中版本是主线构建的加载器要求。既有发行包以其 JAR 声明为准。AtomLib 自身无需 Fabric API，宿主模组可能另有要求。

从发行页下载与 Minecraft 版本和加载器匹配的 JAR，与依赖 AtomLib 的模组一起放入实例的 `mods/`。开发用 Maven ZIP 和离线原生库 ZIP 见[接入指南](https://github.com/NoWordz/AtomLib-Mod/wiki/getting-started)。

### 客户端原生库

| 客户端系统 | JVM 架构 | 原生库来源 |
| --- | --- | --- |
| Windows | x64、ARM64 | 内置于 JAR |
| macOS、glibc Linux | x64、ARM64 | 后台下载，校验后缓存供离线使用 |
| Android | x64、ARM64 | 0.8.2 起后台下载 Skija，Yoga 随安装 JAR 提供 |

本分支使用官方 Skija，依次尝试阿里云、Maven Central、HumbleUI GitHub。macOS 和 Linux 的 Yoga 先用阿里云镜像，再用 Maven Central，Windows 原生库随安装包提供，解压失败时可导入同版本的完整安装 JAR。准备失败时，在主菜单打开 **AtomLib 原生库** 重试。macOS 和 Linux 可导入发行页上对应的离线 ZIP。Android 可导入对应 JVM 架构的 `skija-android-*-0.143.18.jar`，把文件保存在本地即可。专用服务器跳过原生库准备。

## 开发与构建

宿主管理自己的界面、状态和生命周期。使用发行页的本地 Maven 包接入，等原生库就绪后再创建使用 Skija 或 Yoga 的界面。 [客户端原生库接入](docs/wiki/getting-started.md#client-natives)

[接入示例](examples/) · [从源码构建](docs/releasing.md) · [项目状态](docs/STATUS.md)

## 第三方组件与致谢

| 项目或贡献者 | 用途或贡献 |
| --- | --- |
| [ar_zhe / Module Shop](https://github.com/Ar-Zhe/Module-Shop) | 网格、表格与输入设计参考 |
| [Muonium Player](https://github.com/zihe114514/MuoniumPlayer-multiversion) | 渲染参考与 Android GL 重定向代码来源 |
| [AtomChat](https://github.com/NoWordz/AtomChat-Mod) | UI 原语、主题配色与交互设计 |
| [Skija](https://github.com/HumbleUI/Skija)、[HumbleUI Types](https://github.com/HumbleUI/Types) | 绘制与几何类型 |
| [Yoga](https://www.yogalayout.dev/)、[LWJGL](https://www.lwjgl.org/) | 布局引擎及原生绑定 |
| [ICU4J](https://github.com/unicode-org/icu) | 可选段落排版使用的 Unicode 分段 |
| [Lucide](https://lucide.dev/)、[Feather](https://feathericons.com/) | 控件图标 |
| [DuffyBro](https://freesound.org/people/DuffyBro/sounds/319107/) | 反馈音效素材 |
| [Noto Sans CJK SC](https://github.com/notofonts/noto-cjk) | 内置子集字体 |

## 许可证

AtomLib 自有代码采用 [Apache-2.0](LICENSE)，AtomChat 改编内容保留 MIT 许可。第三方声明见 [NOTICE](NOTICE) 和 [licenses](licenses/)。

Copyright © 2026 E33EPUS、NoWordz。
