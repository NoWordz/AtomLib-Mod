# AtomLib 0.11.0 本地候选验收

2026-12-13，上海时间。基线 main `14c5c0a` 加当前工作区。仅本地构建，未提交、部署或发布。保留既有 docs/STATUS.md 与旧工作树差异。

**结论**　一个平台桥可服务多个宿主。静态前景使用新 API 时可以省掉内容重画，并在本机对照中降低大部分提交时间。每帧失效时没有稳定优势。0.10.0-hotfix 的老消费者可以继续运行，业务侧的缓存键、照片回读和调用次数不会被库自动接管。

[方案](../../../superpowers/plans/2026-12-13-atomlib-0.11.0-gpu-rendering.md) · [接入示例](../../../wiki/gpu-layers.md) · [成品与测试清单](packages.json) · [隔离游戏结果](clients.json) · [编辑对照](editing.json) · [性能分组](timings-ms.json)

## A–F 核对

| 阶段 | 交付与检查 | 结论范围 |
| --- | --- | --- |
| A 基线与诊断 | GlBridgePass 记录宿主、目标原因、代次和提交，GpuLayer 记录分配、重画、命中、逐出与释放；保留 GlStateCapture。GlBridgeDiagnosticsTest 和 PresentationCostTest 走真实隐藏 GL | 计时为 CPU 侧。没有全进程 GPU 传输跟踪，不把第三方或驱动内部计为零 |
| B 共享桥 | 八端 MinecraftRenderBridge.openHost，RenderHostIsolationTest 同名宿主独立关闭，拒绝私建桥并给接入提示，旧入口保留 | 同一原生上下文、同一份 AtomLib 内有效。不能合并其他模组私建的 DirectContext |
| C 离屏 | ExternalTargetTest 双顺序、旧代次释放、无效附件、状态与异常恢复；客户端真实借用 FF 的 GlTarget，主目标仍由平台管理 | 支持单采样、非默认、RGBA8 二维纹理的受支持 FBO。外部目标由创建者删除 |
| D GPU 复用 | GpuLayerReuseTest、GpuLayerLifetimeTest，100 帧动态底图一次绘制、99 次复用，预算逐出与回退，Vulkan 缺少分配时不误报命中 | 预算仅含所持基础 RGBA8 层，未包含驱动、字体与整个进程的显存 |
| E 混合绘制 | HybridCompositionTest 检查 SkSL 内容、局部合成、GL 状态及逐字节透明度，破损 shader 单独执行。BackdropPerformanceTest 确认同一快照同半径可复用滤波结果 | 旧背景算法未替换。早期 SkSL 模糊探针仍存在[像素差异](../README.md)，不宣称二者等价 |
| F 消费者 | 六个 A/B 示例构建、三组独立 Paragraph 消费者及缺 ICU 负例。AC 1.2.0 与 FF 0.1.0 同装，先后顺序、渲染和交互；现代四端真实客户端；NeoForge JarJar 双顺序 | 仅覆盖下文列出的环境与操作。未改 AC、FF 生产代码或用户实例 |

### 像素传递核查

| 操作 | 代码路径与数据去向 |
| --- | --- |
| 首次分配 | GlLayerStorage 用空数据分配 RGBA8 纹理，库在 GPU Surface 画入内容。宿主初次使用字形或图片仍可能上传 |
| 重画与命中 | update 变更时在 GPU 目标提交，命中直接返回。drawInto 经 TextureResources 借用或 Vulkan 同设备 Image 快照，compositeGl 直接采样。两条新增交接链无 Java 像素数组中转 |
| 复制与背景 | 原版替换层、世界抓取和滤波可发生 GPU 内复制。没有把 GPU 快照视为无成本操作 |
| 读回 | 对照探针在计时外读像素。FF 自有照片处理、预览仍有读回，AC 原版字形冷准备和实验 HUD 非 GPU 分支见[调研](../../../atomlib-0.11.0-research.md)。未将这些路径归到库的图层命中 |

## 性能证据

14:20–14:31，Fabric 1.21.1、Windows x64、RTX 5060 Laptop、驱动 617.42、JDK 21.0.8、游戏实际 GL 3.2。独立目录，1440×900、GUI 2、帧率选项 260、关闭垂直同步。同装 AC 与 FF，分别无光影和 Iris 1.8.0 + Sodium 0.6.0 + Photon v1.3b。使用[独立客户端探针](GpuMeasure.java)在帧尾对同一 568×300 私有 FBO 画 192 个圆角块、圆点和 12 行文字。只比较新增 API 的同一份负载，未把正式聊天或相册强改成新 API。

每种环境按正序和反序各跑一次，每组 36 帧预热加 120 帧计时。每个环境另做 12 次完整 ARGB 比较，全过。表中是每条路径 240 帧合并后的最近秩 p50 / p95，单位 ms。提交列包含驱动等待，间隔为相邻客户端帧尾探针的时间差，包含游戏其他工作。二者不可相加。未做 GPU 时间归因。两顺序的 p50、p95、p99、最大值依次记录在 [timings-ms.json](timings-ms.json)，数组数值已转成毫秒，键保留原 CSV 列名。

| 同一负载 | 240 帧重画次数 | 无光影提交 | 无光影间隔 | Photon 提交 | Photon 间隔 |
| --- | ---: | ---: | ---: | ---: | ---: |
| 直接画到目标 | 240 | 1.609 / 1.982 | 2.920 / 4.572 | 3.996 / 6.926 | 7.361 / 11.407 |
| 复用后 GLSL 局部合成 | 0 | 1.375 / 1.890 | 2.592 / 4.378 | 3.438 / 5.491 | 5.881 / 8.571 |
| 复用后 Skija 采样 | 0 | 1.511 / 1.845 | 2.526 / 3.645 | 3.443 / 5.667 | 5.576 / 8.063 |
| 每十帧重画一次再合成 | 24 | 1.449 / 2.204 | 2.563 / 3.872 | 3.304 / 5.286 | 5.432 / 8.219 |
| 每帧失效再合成 | 240 | 1.615 / 2.055 | 2.701 / 4.076 | 3.930 / 5.356 | 6.125 / 8.355 |

[无光影原始数据](final-measure.csv) · [Photon 原始数据](iris-measure.csv)。命中组已在预热期绘制，不能外推为首帧免费。无光影每十帧更新的提交 p95 高于直画，整段稳定 GLSL 的间隔 p99 也从 5.850 上升到 6.786 ms。帧率限制、固定顺序和其他线程会影响结果。此前 90 帧上限的探索样本受限帧和并发构建影响，未混入表中。不要据此承诺每个宿主、每种负载都能提速。

### 实际游戏与旧包兼容

- 13:57–13:58 基线，14:20–14:31 候选。聊天 → 卡册 → 聊天 → 卡册 → 编辑中退出，九项操作和磁盘保存通过。反序另同装 A/B 示例共 13 项，示例 B 的正常缓存与零预算直画在 720×400 面板内 RGB 逐像素相同。带 Photon 的九项和编辑保存也通过。
- 14:40–14:42，2560×1600、GUI 5、同一测试图片与 FF 包，13 阶段，旧包 3761 帧、新包 4359 帧。旧 → 新，整段间隔 p95 约 7.89 → 7.25 ms，首开峰值 136.61 → 126.69 ms，首张预览等待 395.32 → 403.97 ms。九张预览摘要逐张相同；每轮 10 次读回，首张 2 次，后八张各 1 次。部分连续编辑峰值上升，仅有一对先旧后新，不能认定库升级直接造成这些变化。此处检查旧消费者行为，FF 未采用新缓存 API。
- 14:45–14:48，补齐资源清单后，最终 1.21.1 包重新通过九项同装关闭检查与 64 项完整操作，含中文输入、滚动、模板切换、动画开关、PNG/JPEG 导入导出、F2 原图和自动卡片。
- 1.21.11、26.1.2、26.2、26.3 Fabric 的独立 GL 客户端分别在 640×360 和 736×424 校验标记、钻石、草方块、附魔剑和空栈。26.2、26.3 Vulkan 客户端在 GUI 层复用并提交；[离屏 Vulkan 检查](LayerPixelCheck.java)另在真实设备上使用独立调度适配，两个目标各 100 帧，4 次重画、96 次命中，各 25600 个 ARGB 像素符合预期。未读 Vulkan 最终交换链像素。

## 构建、自审与独立复核

源码在主线工作树。以下记录均为 2026-12-13 上海时间，本机原始命令、安装包与日志位于 `build/v011-main`，实施代理的红绿记录位于 `build/v011-worker`。这些路径不要求随库安装。

- 14:42–14:46，按 versions/targets.json 选 JDK 17/21/25，设置 ATOMLIB_SKIJA_HOST_GL 为配对输入。gate4 对八端运行 `:build :publishToTestRepository :verifyArtifact hiddenGlTest hiddenGlBrokenShaderTest --offline`，现代端还构建 renderProbeJar，1.21.11 使用 remapRenderProbeJar。8/8 成功，XML 合计 1107 项，1099 通过，8 条条件跳过，0 失败。跳过项均为未启用的 alternateContextCreationOnTheSameHostContext 微基准，功能测试与破损 shader 未跳过。
- 同期根目录 `:core:test :runtime:test :ui:test :frontend-checker:test :publishToTestRepository --offline` 通过。54 + 89 + 226 + 78 = 447 项，无跳过。tools/test_verify_artifacts.py 41 项、test_verify_consumers.py 4 项、test_package_maven_input.py 5 项、test_extract_release_notes.py 2 项、verify_ui_examples.py 3 项通过。两份双语记录经本地 _parity_check.py 检查，14 段均对等，发布说明提取通过。Wiki 代码片段使用实际 1.21.1 类路径编译。
- 14:18–14:20，`python tools/run_packaging.py consumers --maven build/v011-main/maven --jobs 2` 通过；14:26 修正示例 B 后重跑该端 verifyConsumer 及同装游戏。14:47–14:49，最终八包各自通过 Windows x64 Skija raster / Yoga，26.2 和 26.3 另测各 256 个 Vulkan 像素。AtomSound 0.1.1-dev 实包与 NeoForge 1.21.1 使用 JarJarSelector 0.4.1 两种顺序均选中 0.143.18，共存绘制先加载上游和先加载库均通过。首次搭建探针遇到缺少本地 Guava 版本和 JarJar 接口差异，按实际可用依赖和目标加载器签名修正后通过。
- 14:49 核对最终 ZIP、各目标当前源码与构建输入，8 个主 JAR 与 Maven 内对应主件逐字节相同，着色器与资源清单通过。早期素材清单遗漏 layer/composite.frag，补登后全量重建，与此前游戏验证包解压比较，八包都只改变 assets/MANIFEST.sha256、META-INF/atomlib/fcl/mechanism.sha256；其余条目含全部代码和 shader 字节相同。沿用先前相同代码上的图形验证，最终包未重跑所有现代游戏。具体前后摘要见 packages.json。
- 只用一位子代理顺序实施，主代理独立复核实际接线、差异、成品及实机。发现小预算逐出后无可靠回退查询、Vulkan 空分配、字体重复登记和着色器漏验，补 isReady、UNAVAILABLE、资源所有权修复和验包负例后复测。曾在并行取到过渡源码时发生编译与用例发现失败，已用最终一致版本逐端重跑。
- 初次聊天教程尚未淡入，延后自动点击后通过。26.x 物品组件需进入世界后绑定。两套渲染曾读取不同的附魔时间，测试现同步冻结和恢复当前选项与已提取的值。26.1.2 首次测试世界缺平坦世界设置，补齐隔离夹具后，缩放过渡时又出现前后尺寸错位。实测主目标停留 640×360；查字节码确认 MC 轮询前清除 resize 标记，把测试触发移至清标记后、轮询前，保留原超时和逐像素断言，默认启动设置复验通过。离线账号有 Realms 鉴权警告，测试世界另有既有资源包警告，未进行联网验证。

**范围限制**　实机限 Windows x64 本机与隔离游戏目录。未做完整玩家整合包、多人实服与所有聊天消息组合、系统 IME 选词、全平台硬件、长时间显存压力或全进程 GPU 调用跟踪。未将本地结果冒充远端 CI。旧背景模糊不改算法，游戏默认未启用 AC 实验开关。
