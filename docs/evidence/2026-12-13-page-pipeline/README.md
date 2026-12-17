# 0.11.0 标准页面与局部重绘验收

2026-12-13。Windows x64，本地候选 main。入口见[选型指南](../../wiki/choosing-atomlib.md)、[页面接线](../../wiki/page-pipeline.md)和[示例 B](../../../examples/b/1.21.1-fabric/src/main/java/com/atom/example/b/fabric/TrailScreen.java)。未修改 AC、FF 或玩家实例，未提交或发布。

## 真实 Minecraft 验收

19:17–19:18，Fabric 1.21.1、JDK 21、RTX 5060 Laptop、1440 × 900、GUI 缩放 2。隔离单人世界启用 JFR，用[客户端探针](Regression.java)切换标准页面、点击地图和开关、关屏重开、打开旧手工图层页，进程正常退出。AtomLib 安装包 SHA-256 以 5177a7f3 开头。[实机输入](run.json) · [操作结果](observed.txt) · [全屏 RGBA 对照](pixels.json) · [JFR 归类](draws.json) · [原始计数与桥内耗时](jfr.txt)

| 窗口 | 页面呈现 | 地图 | 开关 |
| --- | ---: | --- | --- |
| 8 MiB，两次切换 | 650 | 重画 1，复用 649 | 重画 3，复用 647 |
| 0 字节，一次切换 | 426 | 直画 426 | 直画 426 |
| 重新打开 8 MiB | 215 | 重画 1，复用 214 | 重画 1，复用 214 |
| 700416 字节，一次切换 | 619 | 重画 1，复用 618 | 直画 619 |

地图按自身标题缓存，路线是每次呈现时由宿主决定是否绘制的动态前景。开关由标签和布尔值决定。所有驻留层均有对应释放记录。部分预算时只容纳一张地图，并没有为开关反复逐出地图。双区域零预算时均记录 page budget。主目标每帧仍要合成。

| 状态 | 8 MiB | 只够缓存地图 | 零预算 |
| --- | --- | --- | --- |
| 关闭 | [图](cached-off.png) | [图](partial-off.png) | [图](direct-off.png) |
| 打开 | [图](cached-on.png) | [图](partial-on.png) | [图](direct-on.png) |

以 8 MiB 两种状态分别对照部分预算和零预算，另比较[再次关闭](cached-off-again.png)和[重开](reopened.png)与首次关闭状态。六组整帧 RGBA 每通道差异均为零。打开和关闭之间有 5606 像素变化，含地图路线 2446 和开关区域 3160。[旧手工图层页面](manual.png)仍可打开。第一轮截图中右上角的世界备份通知随时间变化，后续等通知结束后再截图，全屏无裁剪、无遮罩。

本轮主目标单次调用的墙钟中位数在全缓存和零预算窗口分别为 0.760 和 1.031 ms。该口径不含页面准备、独立层绘制和游戏其他阶段。首次地图层单独耗时 38.792 ms，包含冷提交。各窗口顺序和帧数不同，录制时并行构建，不能据此计算整帧加速比或推断 AC、FF 帧率。两宿主在隔离世界同装，未迁移它们的页面。AC 许可路径及 WoVer 标签的既有日志告警仍在。

## 代码与构建

- [早期接入](onboarding.txt)使用[空工程脚本](before-java.gradle)运行 atomlibRenderGuide。未创建 src 目录、未应用 Java 插件或引入 MC。Gradle 输出与随检查器 JAR 提供的指南和仓库原文一致。严格模式和提示模式的风险、正确入口、显式缺失输入共五项通过。[示例扫描](examples.txt)中标准与旧入口同时存在。
- [页面测试](../../../platforms/shared/src/test/java/com/atom/lib/client/render/PageRendererTest.java)和[区域测试](../../../platforms/shared/src/test/java/com/atom/lib/client/render/PageRegionTest.java)在每个平台覆盖 10 个用例，含单独的透明分组舍入诊断。[逐端用例](pages.json) · [构建、测试、跳过项及摘要](checks.json)。
- 实测先捕获到半像素横移后硬裁剪边偏一列。改为在目标物理坐标量化硬裁剪边，保留内容的分数位移。与每次从头绘制的独立透明分组参考逐像素对照，覆盖横纵小数坐标、局部裁剪、缩放、重叠、隐藏、移除、资源重载、失效、逐出、同名宿主与失败恢复。未放宽像素断言。另测直接把图元逐个混入有色底图，Fabric 1.21.1 有 8 个通道值不同，最大差 1。该类绘制应选 plan.draw。
- 19:01–19:03 根工程运行 `:core:test :runtime:test :ui:test :frontend-checker:test :publishToTestRepository`。470 通过，其中检查器 80 项重跑。core、runtime、ui 源码与配置未改，Gradle 判定 UP-TO-DATE，沿用 18:36–18:38 的 390 项结果。19:17–19:22 八端 `:build :publishToTestRepository :verifyArtifact hiddenGlTest hiddenGlBrokenShaderTest` 共 1227 通过，8 项可选微基准跳过。首轮 Fabric 1.20.1 用例误期望 UnsupportedOperationException，按既有 RenderHost 契约改验 IllegalStateException 后重跑通过。
- 六个 verifyConsumer、三个段落消费者和缺 ICU 负例通过。Forge 示例 B 首次验证 Maven 服务器时 TLS 握手失败，保留证书校验重试通过。双语日志校验各 14 段，示例静态检查 3 项通过。开发输入由 tools/package_maven_input.py 从本轮独立 Maven 目录打包。证据与最终包在本地 build/page-pipeline 生成，成品目录 candidate。
- 一位子代理依次实现管线及区域机制，主代理审查产品和测试。子代理独立复核主代理的指南、示例和实机证据。未覆盖真实 Vulkan 游戏客户端、其他系统和长时间显存压力。未验证第三方任意自绘的自动失效，宿主必须声明影响区域像素的不可变输入。
