# AtomLib 独立宿主模板

[English](README_EN.md) · [Fabric 1.21.1 原工程](fabric-1.21.1/README.md) · [生成与验证脚本](starter.py)

选一个目标，解压对应的 `atomlibstarter-<Target>.zip`，按包内 README 使用 JDK 和 AtomLib Maven 开发输入。每个工程有自己的 Gradle Wrapper，可单独复制到仓库外。Fabric 工程还使用匹配的 Fabric API。不要在同一实例安装多个同 ID 示例。

**只有安装可选的示例模组 `atomlibstarter` 才会注册 O 键。** 进入世界按 O 打开，按空格或点击控制栏暂停与继续，Esc 关闭。背景和控制栏使用独立缓存，卫星与尾迹按每次呈现的时钟绘制。默认不开启诊断。

| Minecraft | 加载器 | JDK | 目标 |
| --- | --- | --- | --- |
| 1.20.1 | Fabric | 17 | `1.20.1-fabric` |
| 1.20.1 | Forge | 17 | `1.20.1-forge` |
| 1.21.1 | Fabric | 21 | `1.21.1-fabric` |
| 1.21.1 | NeoForge | 21 | `1.21.1-neoforge` |
| 1.21.11 | Fabric | 21 | `1.21.11-fabric` |
| 26.1.2 | Fabric | 25 | `26.1.2-fabric` |
| 26.2 | Fabric | 25 | `26.2-fabric` |
| 26.3 | Fabric | 25 | `26.3-fabric` |

## 从本仓库生成

在仓库根目录使用 Python 3.11 或更高版本。每次指定新的输出目录。只生成 ZIP 不要求安装 JDK。

```sh
python templates/starter.py --out build/starter-eight/packages
python templates/starter.py --out build/starter-eight/verify --repo build/phase-detail/maven --jobs 2
```

第一条命令输出八个独立工程到 `zips/`。第二条同时解压到 `projects/`、离线构建并检查宿主 JAR，日志在 `logs/`，结果见 `results.json`。把 `--repo` 换成实际含 `com/atom/lib` 的 Maven 目录。用 `--target 26.2-fabric` 可只处理指定端。全量构建应配置 `JAVA17_HOME`、`JAVA21_HOME`、`JAVA25_HOME` 和对应 Gradle 依赖缓存。脚本不会启动游戏或部署。

[原工程](fabric-1.21.1/) 提供共用画面、时钟和语言资源，[适配文件](ports/) 处理加载器、输入和 GUI 版本差异。1.20.1 Fabric 模板按 Fabric API 0.92.6 的依赖下限使用 Loader 0.16.10。1.21.11 起走 GUI 纹理预约和借帧，旧端先提交原版批次再画主目标。构建检查不能替代实机验收。
