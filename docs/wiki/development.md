# 开发与排查

## 获取与构建

项目版本号来自 `gradle.properties`。安装 JAR 与本地 Maven 输入包见 [Releases](https://github.com/NoWordz/AtomLib-Mod/releases)，尚无托管的公共 Maven 仓库。坐标与安装步骤见 [getting started](getting-started.md)。两个独立宿主样例位于 `examples/a` 和 `examples/b`，新会话与输入接线分别见 `AppearanceRecipe` 和各平台 `ControlsRecipe`。

在仓库根目录使用 JDK 17，并提供本机存在的测试字体：

```powershell
.\gradlew.bat :core:test :runtime:test :ui:test --no-daemon "-PatomlibTestFont=C:/path/to/font.ttf"
python tools/test_verify_artifacts.py
python tools/test_verify_consumers.py
python tools/verify_ui_examples.py
python tools/run_packaging.py all --jobs 1
```

各目标目录在 `platforms/`。Forge 1.20.1 用 JDK 17，Fabric 1.21.1、Fabric 1.21.11 和 NeoForge 1.21.1 用 JDK 21，Fabric 26.1.2、26.2 和 26.3 用 JDK 25。 [兼容性表](../../README.md#兼容性)`--offline` 仅适用于依赖已在本地缓存时。更多步骤见[打包说明](../packaging.md)。

## 排查

- **启动时缺依赖或不兼容**：先核对 Minecraft、加载器、JVM 架构、库包及宿主编译版本。版本号范围宽不代表实际 API 一定兼容。
- **字符缺失或换行不同**：调用 `registerDefaults()`，或由宿主补充字体；内置字体是子集，不含所有 Emoji 与扩展字符。`WORD` 与 `CJK_UI` 是不同策略。
- **文字位置与点击不一致**：绘制和输入使用同一 `PresentationFrame`，转发完整输入生命周期；检查宿主是否重复应用像素比例。
- **模糊或物品图标异常**：先核对渲染线程、桥回调范围、资源的帧生命周期及支持的 framebuffer；离屏用例不保证与其他渲染模组兼容。

实际游戏、ARM64、长期资源使用和部分渲染模组组合仍需验证。来源及第三方声明见[来源记录](../provenance.md)，当前验证边界见[项目状态](../STATUS.md)。
