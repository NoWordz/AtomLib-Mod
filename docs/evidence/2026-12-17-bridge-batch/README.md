# 连续页面合批与借图复用

[English](README_EN.md) · [接入说明](../../wiki/page-pipeline.md) · [采样](ab.csv)

2026-12-17 19:08–19:12，Windows x64，Fabric 1.21.1，JDK 21。现役 main 14c5c0a 含未提交代码。在平台工程运行 `gradlew.bat --offline --max-workers=2 hiddenGlTest hiddenGlBrokenShaderTest :build :verifyArtifact`，161 项通过，跳过可选上下文创建微基准。日志在仓库根目录的 build/bridge-batch/second.log。独审后补查同名宿主拒绝、回调中改数组、异常恢复、交替借图、模拟提交失败后的清理和释放回调异常。未模拟真实驱动丢失。

两页分别绘制与合批的像素相同。JFR 记录两次独立主目标调用和一次合批调用，每次提交一次，捕获调用数量相同。连续两次画同一层只有一个待释放图像，A、A、B、A 共三个。借图时间包括复用查询。未更改跨帧所有权或削减单次状态保护。

另用 [测试代码](BatchMeasureTest.java) 及 [本地构建脚本](local.gradle) 在 24×12 目标上对照背景与半透明缓存区域。复验时分别放到根目录 build/bridge-batch/src 和 build/bridge-batch，平台工程运行 `gradlew.bat --offline -I ../../build/bridge-batch/local.gradle -PatomlibRenderEvidence=../../build/bridge-batch/gl hiddenGlTest --tests "*BatchMeasureTest"`。先预热两轮，再交替顺序六轮，每种方式各 960 次，按最近秩统计。两页合计中位数从 0.4703 降到 0.2427 ms，P95 从 0.6682 降到 0.3720 ms。仅统计呈现调用的线程耗时。每组外同步及像素读回仅供测试。未测试游戏整帧、其他平台或实际宿主，未更新上批八端候选。
