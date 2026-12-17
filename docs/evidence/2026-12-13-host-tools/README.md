# 0.11.0 候选 · 开发期接入、绘制归因和控件扩展

2026-12-13，Windows x64。本地 main 的未提交候选。[接入文档](../../wiki/render-check.md) · [宿主设计与草稿](../../wiki/design-families.md) · [构建记录](checks.json)

## 单包复现和接入检查

[四个原包及 SHA-256](hosts.txt) 由本地 Maven 中的 atomlib-frontend-checker 0.11.0 加 ASM 9.9，执行 `java -cp <checker和ASM> com.atom.lib.frontend.checker.RenderCheck <宿主Jar>`。无需载入宿主，也没有修改 AC 或 FF。

| 输入 | 实际结果 |
|---|---|
| FF acb6cc7c，崩溃时备份原包 | 在 WorkspacePainter 构造器第 20 行发现 AL001。原同装堆栈在第 42 行首次 drawFrame 才失败 |
| FF 1050cee0、c5f86174 | 两份均使用 get，零风险。各有手动包装目标与提交两条提示 |
| AC 1.2.0 2b537591 | 使用 get，零风险。9 条线索含解码、预热和手动绘制。无法根据静态调用数量推断帧频 |

[Gradle 集成](gradle.txt)用独立的 main + client 工程，client 编译依赖 main。严格模式阻断私建桥，提示模式继续，合法入口继续。显式追加不存在的 JAR 在严格模式阻断，普通模式提示。记录里的两次 BUILD FAILED 是预期负例，检查同时确认 runClient 没有执行。附[复现脚本](check_gradle.py)，在本地工作树根运行，使用 build/host-tools/maven。六个真实示例的 [任务摘要](examples.txt) 另列。只安装运行时不会替开发者运行检查。

## 实机调用拆分

本机 RTX 5060 Laptop、JDK 21、Fabric 1.21.1、隔离单人世界，启用 [JFR 配置](../../../tools/render/atomlib.jfc)。两轮均加载了与本次交付同 SHA 的 AtomLib 49ee3f87。使用 `java tools/render/RenderReport.java <recording.jfr>` 重放。录制包含冷启动、栈采集和后台构建干扰，只验证阶段归属，不能据此宣布提速或横向比较两个宿主。

1. 18:37–18:38，[AC 1.2.0 + FF c5f86174](legacy2.json) 在同一实例中切换聊天和卡册，[9 项操作](regression.tsv)及退出后编辑内容读回通过，进程退出 0。日志显示一个 Minecraft GL 上下文创建并关闭。[旧入口栈提示](legacy2.txt)能识别 SkiaGraphics.draw 和 WorkspacePainter.draw。前一轮使用旧探针，首次聊天引导未关闭，未计通过。换用已有的引导处理探针 698d8de2 后重跑。保留 AC 许可文件路径和 WoVer 世界标签日志告警。
2. 18:41–18:42，[示例 A](named1.json) 的两个独立主题窗口、重开第一窗口和关闭均成功，[观察结果](observed.txt)与[按实例分组的诊断](named1.txt)显示同名三次打开获得独立记录。该轮同装的 FF 是种子包 83ae851e，未用它测卡册，新增滑块和分段选择的像素及输入另由 UI 测试验证。

| 旧入口方法 | 桥调用 | 桥内合计 ms | 回调 ms | 状态 ms | 桥提交 ms | 回调占比 |
|---|---:|---:|---:|---:|---:|---:|
| AC SkiaGraphics.draw | 448 | 1737.223 | 982.505 | 285.914 | 452.996 | 56.6% |
| FF WorkspacePainter.draw | 632 | 2851.467 | 2351.859 | 465.836 | 20.570 | 82.5% |

分母是该方法经过桥的墙钟时间。FF 在回调里包装自己的离屏表面并手动提交，计入回调。表中的桥重建为零不代表手动包装为零。AC 的预热和另外两次调用单列于原报告。桥外的 GLSL、逻辑、布局、整帧以及 GPU 执行时间都不能由表中数据推导。两种旧接法均未观察到 AtomLib GpuLayer 事件，仍可有自己的缓存。

## 质量检查

- 18:36–18:49 本地根工程 `:core:test :runtime:test :ui:test :frontend-checker:test :publishToTestRepository`，检查器后续单独重跑。470 项通过，含 [5 项滑块和分段回归](../../../ui/src/test/java/com/atom/lib/controls/FamilyRangeChoiceTest.java)。原控件入口保留。独立审查后修正附加路径遗漏、渐变定位和尝试计数文案，增量复核通过。
- 八目标 `:build :publishToTestRepository :verifyArtifact hiddenGlTest hiddenGlBrokenShaderTest`，1147 通过，8 项同一可选上下文微基准跳过。含关闭诊断、异常回调、同宿主缓存命中、两个宿主与三种 GL 路径。检测不增加像素读回，JFR 默认关闭。未验新增工具的真实 Vulkan 游戏、其他操作系统、长期显存或全帧 A/B。
- 六个 `verifyConsumer`、三个段落消费者和一个缺 ICU 负例通过。NeoForge 初次离线缺 ASM 9.9 元数据，给 Gradle 9.2.1 补齐后离线重跑。早期误用 JDK 25 启动 Gradle 8.8、并行编辑时未完整的控件源和不存在的示例路径均已改用正确环境及真实工程重验。最后仅增加 releaseIfOpen 检查，重跑检查器测试、独立工程和原包扫描，复用六个示例的编译和游戏包结果。
- Edge 执行 [test_recipes.py](../../../tools/html-native/test_recipes.py)，验证 DPR 2 下实色、四角、双阴影、渐变、过渡和不支持项。[四组导出](recipes.json)中可用表达式已对本轮 Fabric JAR 编译运行。[真实 FF 页签](draft.txt)解析到三层阴影和贝塞尔过渡，底边缺失时明确提示，未生成完整表面。只导出材质和曲线片段，不等于整页自动迁移或 SSIM 保证。
- 产物在本地 build/host-tools/candidate。八端生产输入与构建前后记录对应，Maven ZIP 校验通过。未提交、推送、发布或部署。
