# 使用 AtomLib 前先选绘制方式

0.11.0 开发候选。版本和加载器要与开发输入及运行包一致。宿主掌握界面、业务状态、输入、交互和生命周期。下列能力可分别选用，无需更换设计风格。

## 先看哪些工作可以省掉

| 需求 | 复用入口 | 宿主仍然负责 |
| --- | --- | --- |
| 新页面需要排版，局部内容偶尔变化 | PageRenderer 复用 Yoga、按区域比较输入、管理 GPU 缓存并按顺序绘制 | 定义区域、纯绘制函数和不可变输入。转发输入事件，关闭页面 |
| 每帧都在变的画面 | 在页面中直画动态部分，或直接用 RenderHost | 推进动画、准备数据和控制采样范围 |
| 已有自己的排版、控件、缓存或合成器 | 保留其实现，选择 RenderHost、GpuLayer 或 PaintCache 中需要的部分 | 自己控制绘制时序、资源和失效范围。自有 GL 目标可交给 drawGlTarget |
| 需要整套样式和交互 | HostDesign 按宿主共享定义，AppearanceSession 按窗口隔离输入和动画 | 定义颜色、材质、角色和动效。自绘可只读取设计快照 |

共用桥会获得上下文复用和状态保护。接入页面管线并声明稳定区域后，命中才会省去重画。仅安装 AtomLib 无法自动缓存宿主回调。每帧变化的区域反复写入离屏层可能更慢。宿主自己的优化可以留在宿主内部，不要求注册全局主题或交出绘制权。

## 从第一屏起遵守的约定

1. 使用匹配的 AtomLib 开发输入和客户端依赖。不要重复打包 Skija 或 Yoga。等待原生服务 AVAILABLE，再在渲染线程调用 MinecraftRenderBridge.openHost。原有 get() 仍可用。
2. 同一个 MC 原生上下文只由一座桥管理。自建离屏纹理也不创建第二座 SkijaRenderBridge 或 DirectContext。窗口仅释放自己的页面、图层、目标和 RenderHost，不关闭平台单例。
3. 先提交应处于下方的 MC 批次。按 capabilities 选目标。旧版支持时可直画主目标，现代 GUI 在正确层级预约并在借帧中绘制。Vulkan 不走裸 GL。Canvas 和 BorrowedFrame 不能带出回调。
4. 只缓存局部纯前景。颜色、文案、图像版本等要进入不可变输入。布局或数据更新在绘制函数外执行。频繁变化的内容直接画。透明背景需要每帧合成，禁止取回游戏画面再上传来实现缓存。
5. 在实际客户端模块启用 RenderCheckPlugin。运行 ./gradlew atomlibRenderGuide 查看本页，./gradlew atomlibRenderCheck 扫描编译产物。直接从 IDE 运行主类须另外配置启动前任务。风险提示不能替代同装和重载验证。

## 从可运行示例开始

八端均有独立宿主模板。仅示例模组 atomlibstarter 注册 O 键来打开动画示例。单装 AtomLib 不添加快捷键或界面。按需录制时使用 docs/wiki/performance-panel.md 中的本地性能面板。

- examples/b/1.21.1-fabric 的 ExampleClient.pipelineScreen 是标准页面入口，screen 保留手工管理图层的示例。examples/a 展示独立控件会话。
- 仓库 docs/wiki/page-pipeline.md 说明页面接线和自动失效。docs/wiki/render-check.md 包含 Gradle 配置和 JFR 诊断。docs/wiki/gpu-layers.md 说明自有目标和不同版本的时序。
- 先对比稳定画面、只改一处和零预算回退。确认目标像素一致，再看绘制次数和帧时间。宿主的业务计算不在桥内计时范围内。
