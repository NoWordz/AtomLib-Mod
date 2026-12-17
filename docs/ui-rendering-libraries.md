# UI 渲染前置库续研｜AtomLib 可以替宿主省掉哪些工作

2026-12-13 · [上轮调研](atomlib-0.11.0-research.md) · [新对照的源码和原始数据](evidence/2026-12-13-ui-libraries/README.md) · [0.11.0 现有接法](wiki/gpu-layers.md)

**建议下一步先做好一个会动、能交互的分层示例，再做一个能解释重画原因的检查器。** 宿主只需说清哪些内容变了，库可以负责资源有效期、平台路径、失效后的正确重画和诊断。界面树、数据来源和业务事件仍由宿主选择。先在 AC 和 FF 各试一处，再决定哪些重复工作值得升成公共 API。

本次取 15 个仓库的源码快照，沿实际入口看渲染、缓存、交互或像素传递。下文外链均固定到具体提交，部分为开发分支，例如 owo-lib 的 `braid-ui`、MCEF 的 `1.21.4` 和 FerricOxide 的 `releases/26.1.2`。这些是设计参考，未运行竞品，不能依此比较它们的帧率或承诺版本兼容。文中“建议”和“试验”均未改变产品行为。

## 一、最重要的选择是缓存哪一段

设想聊天页有底板、消息、悬停行、闪动光标，后面还有实时世界。只要把光标放进整页缓存，光标一动就要重画其余所有内容。即使渲染器很快，增加的离屏步骤也可能把收益吃掉。

| 宿主能保证什么 | 优先做法 | 仍要支付的成本 |
|---|---|---|
| 文字内容、字体、宽度稳定，只有位置在变 | 先复用排版结果，必要时按段录制 Picture | 回放时仍栅格化，字形、缩放和采样要核对 |
| 固定物理尺寸的复杂前景反复出现 | 局部 GpuLayer，变化时重画 | 显存、贴图和失效帧的额外绘制 |
| 只有个别光标、选区或进度在变 | 静态部分保留，动态部分按原顺序直画 | 每帧仍要提交当前层、推进动画和输入 |
| 整体每帧变化，或直接画几笔即可 | 在一个合法的 Skija 回调里直画 | 正常绘制成本，避免额外中间层 |
| 当前世界、物品闪光、视频或临时纹理 | 按有效期取得当帧内容，单独绘制 | 动态源无法仅凭对象地址判定没变化 |

**用自己的候选包验证。** 在同一 568×300 不透明面板上绘制 192 个圆角块、192 个圆和 12 行文字，光标每帧移动。下表为正序 / 反序进程的批均摊毫秒，越低越好。所有路线都通过同一个桥绘制到外部目标，独立比较缓存粒度。

| 底板变化 | 全部直画 | 录底板指令再回放 | 底板存 GPU，光标直画 | 光标也进 GPU 层 |
|---|---:|---:|---:|---:|
| 固定 | 0.567 / 0.578 | 0.539 / 0.496 | **0.335 / 0.327** | 1.014 / 0.957 |
| 每十帧 | 0.511 / 0.516 | 0.518 / 0.522 | **0.347 / 0.364** | 0.849 / 0.826 |
| 每帧 | **0.476 / 0.610** | 0.500 / 0.747 | 0.863 / 1.322 | 0.847 / 1.066 |

两轮 144 次全幅 RGBA 对照通过。固定底板分层后批均摊低约 41%–43%。每十帧更新低约 29%–32%，但提交 p95 从 0.681 / 0.691 升至 0.824 / 0.885 ms。每帧变化时直画胜出。**即便保存了指令，也不代表能省掉同样多的 GPU 工作。** 这是单机隐藏 GL 的热态墙钟，含批末等待。没有测独立 GPU 时长或游戏 FPS，不能据此规定统一的更新频率阈值。[完整方法与异常批次](evidence/2026-12-13-ui-libraries/README.md)

## 二、同样是 Skija，放在哪一层画会决定能不能共存

### SkijaRenderer 与 BlackSkija

**最简单的一条路适合固定在最上面的覆盖层。** SkijaRenderer 的 [README](https://github.com/Noamm9/SkijaRenderer/blob/52b6368c969069da14208e5b94797db506086d0b/README.md#L6) 提到画中画。本次快照实际由 [GameRendererMixin](https://github.com/Noamm9/SkijaRenderer/blob/52b6368c969069da14208e5b94797db506086d0b/src/main/java/com/github/noamm9/skijarenderer/mixin/GameRendererMixin.java#L16-L25) 在 render 尾部调用 [SkijaCompositor](https://github.com/Noamm9/SkijaRenderer/blob/52b6368c969069da14208e5b94797db506086d0b/src/main/kotlin/com/github/noamm9/skijarenderer/skia/SkijaCompositor.kt#L16-L35)，取得主目标 GL 颜色纹理，不清底，按 GUI 比例绘制队列。[SkijaGlSurface](https://github.com/Noamm9/SkijaRenderer/blob/52b6368c969069da14208e5b94797db506086d0b/src/main/kotlin/com/github/noamm9/skijarenderer/skia/SkijaGlSurface.kt#L31-L70) 负责绑定、重置 Skia 状态和提交。短入口值得学，但尾部统一画无法表达“暂停菜单下面、世界上面”。

**BlackSkija 值得重点追踪。** 它的 [合成器](https://github.com/DreamcastERA1/BlackSkija/blob/5ee38f1eb88f8ea08cf21be6112c3ef876abf6d8/platform/shared/src/main/kotlin/org/blackaddons/blackskija/backend/common/SkijaCompositor.kt#L109-L164) 在提取时记住 HUD 和屏幕的队列分界，提前在正确层次登记贴图，随后[分段填充 HUD、屏幕和顶层](https://github.com/DreamcastERA1/BlackSkija/blob/5ee38f1eb88f8ea08cf21be6112c3ef876abf6d8/platform/shared/src/main/kotlin/org/blackaddons/blackskija/backend/common/SkijaCompositor.kt#L232-L266)。[提取钩子](https://github.com/DreamcastERA1/BlackSkija/blob/5ee38f1eb88f8ea08cf21be6112c3ef876abf6d8/platform/shared/src/main/java/org/blackaddons/blackskija/mixin/GuiExtractMixin.java#L30-L48) 配合 [GuiRendererMixin](https://github.com/DreamcastERA1/BlackSkija/blob/5ee38f1eb88f8ea08cf21be6112c3ef876abf6d8/platform/shared/src/main/java/org/blackaddons/blackskija/mixin/GuiRendererMixin.java#L27-L34) 排除提取期间的嵌套渲染。与 AtomLib 现有现代 GUI 预约机制方向一致。遇到 HUD 缓存模组提前绘制局部帧时，必须知道本次回调属于谁、写到哪里、何时消费。额外调用一次 render 不一定代表游戏进入下一帧。

它还把三种复用分开了。

1. [FrameSignature](https://github.com/DreamcastERA1/BlackSkija/blob/5ee38f1eb88f8ea08cf21be6112c3ef876abf6d8/platform/shared/src/main/kotlin/org/blackaddons/blackskija/api/FrameSignature.kt#L28-L64) 比较记录的值和引用，动态内容可标为易变。[合成器](https://github.com/DreamcastERA1/BlackSkija/blob/5ee38f1eb88f8ea08cf21be6112c3ef876abf6d8/platform/shared/src/main/kotlin/org/blackaddons/blackskija/backend/common/SkijaCompositor.kt#L299-L315) 还把窗口、GUI 尺寸、层分界、字体代次、抗锯齿纳入判定。优点是普通调用者能少写失效逻辑，代价是每帧仍需收集参数。AtomLib 允许任意 Canvas 回调，库看不到闭包里的业务依赖。建议只对库完全掌握的控件提供自动判定，开放回调保留显式版本。
2. [SkijaLayer](https://github.com/DreamcastERA1/BlackSkija/blob/5ee38f1eb88f8ea08cf21be6112c3ef876abf6d8/platform/shared/src/main/kotlin/org/blackaddons/blackskija/api/SkijaLayer.kt#L8-L42) 保存线条、文字等的绘制指令，[回放实现](https://github.com/DreamcastERA1/BlackSkija/blob/5ee38f1eb88f8ea08cf21be6112c3ef876abf6d8/platform/shared/src/main/kotlin/org/blackaddons/blackskija/api/Skija.kt#L477-L522) 用 PictureRecorder 和 drawPicture。[物品与实体入口](https://github.com/DreamcastERA1/BlackSkija/blob/5ee38f1eb88f8ea08cf21be6112c3ef876abf6d8/platform/shared/src/main/kotlin/org/blackaddons/blackskija/api/Skija.kt#L189-L200) 会拒绝录入单帧借用资源。AtomLib 的 [PreviewPageTransition](../ui/src/main/java/com/atom/lib/design/preview/PreviewPageTransition.java#L195) 已有录制先例。可以先试可缩放的矢量装饰，动态视频和借图排除在外。
3. [WrappedTextureCache](https://github.com/DreamcastERA1/BlackSkija/blob/5ee38f1eb88f8ea08cf21be6112c3ef876abf6d8/platform/shared/src/main/kotlin/org/blackaddons/blackskija/backend/common/WrappedTextureCache.kt#L8-L47) 按纹理视图身份及预乘方式复用包装对象。包装仍可指向更新中的纹理。要区分“可以继续引用这个对象”和“上次画出的像素还正确”。外部资源重建看 identity 与 generation，图层内容变化看 revision，两者不能互相代替。

**给 AtomLib 的取舍。** 保留单桥和按宿主隔离的 [RenderHost](../platforms/shared/src/main/java/com/atom/lib/client/render/RenderHost.java)。旧端能直画时允许直画，已有私有 FBO 时显式借用，现代端按层预约。增加样例验证 HUD、暂停菜单、物品、tooltip、第三方提前提交、同名附件重建。禁止把所有宿主塞进帧尾全局队列。共享桥只能对参与契约的宿主负责。

## 三、让开发者自然用上复用能力

### PolyUI 与 Vellum 提醒我们，帧更新和像素更新要分开

PolyUI 的 [Drawable](https://github.com/Polyfrost/polyui-jvm/blob/d0b50fae1f482f5c922a082bf7a8e87db70a585b/src/main/kotlin/org/polyfrost/polyui/component/Drawable.kt#L141-L150) 将重画请求向父级传播，[绘制逻辑](https://github.com/Polyfrost/polyui-jvm/blob/d0b50fae1f482f5c922a082bf7a8e87db70a585b/src/main/kotlin/org/polyfrost/polyui/component/Drawable.kt#L240-L271) 允许干净的子树直接贴已有 framebuffer。[PolyUI 主循环](https://github.com/Polyfrost/polyui-jvm/blob/d0b50fae1f482f5c922a082bf7a8e87db70a585b/src/main/kotlin/org/polyfrost/polyui/PolyUI.kt#L425-L454) 还有暂停绘制的条件。不过同仓 [SkijaRenderer](https://github.com/Polyfrost/polyui-jvm/blob/d0b50fae1f482f5c922a082bf7a8e87db70a585b/skija-impl/src/main/kotlin/org/polyfrost/polyui/renderer/impl/SkijaRenderer.kt#L238-L259) 的几个 framebuffer 方法是空实现，不能把接口当成后端已验证。每条能力必须有能画出像素的示例。

Vellum 的 [Document](https://github.com/MaxLeiter/vellum/blob/2c2e99b3215d422815b282e78855449a92d652b9/engine/src/main/java/dev/vellum/engine/dom/Document.java#L393-L425) 分别回答“下一帧有没有工作”和“自动测试能否稳定取样”。光标闪动、无限动画和计时器会影响前者，后者可以忽略永不结束的活动。这个区分比单一 dirty 布尔值有用。MC 每帧仍需呈现已经缓存的 UI，测试也不该等到光标永远不动。

**AtomLib 的实际陷阱。** [GpuLayer.update](../platforms/shared/src/main/java/com/atom/lib/client/render/GpuLayer.java#L60) 命中时直接返回。[UiSession.paintInternal](../ui/src/main/java/com/atom/lib/controls/UiSession.java#L297) 同时推进动画并在绘制成功后[发布命中几何](../ui/src/main/java/com/atom/lib/controls/UiSession.java#L379)。[VirtualCollection](../ui/src/main/java/com/atom/lib/controls/VirtualCollection.java#L112) 也在 paint 阶段记住显示帧。把整个 session.paint 包在 layer.update 里，命中后可能留下旧命中区域、漏掉本帧焦点或动画推进。此为源码推导的接入风险，未认定现有宿主已经触发。

**现在就能采用的接法** 是只缓存无副作用的底板绘制函数，让 UiSession 在正常目标上继续执行。不要把负责响应点击、记录可见区域、登记物品或推进动效的函数一起缓存。若一个悬停底色本应位于文字下方，分层顺序仍然是底板 → 悬停色 → 文字 → 光标。把所有动态内容最后统一画会改变遮挡。

| 谁最清楚变化 | 示例 | 建议动作 |
|---|---|---|
| 宿主 | 消息编辑、照片参数、选区、业务图片异步完成 | 只递增受影响内容的版本。同一对象原地改像素也必须通知 |
| UI 组件 | 字体、行宽、密度、主题、动效、悬停 | 区分重新排版、重画像素、只变合成位置。文字采样相位变化要重验 |
| 平台桥 | 后端可用性、资源重载、目标代次、借图退役、预算逐出 | 沿用现有安全检查。呈现前查 isReady，丢失时走相同裁剪和坐标的直画路径 |
| 需要每帧更新的源 | 世界背景、光标、物品闪光、视频 | 保持原有采样阶段，只复用不随其变化的部分 |

这些依赖要分别记录。不要把多个计数器相加或只比较截断哈希。若要减少宿主代码，可以由样例持有一份不可变依赖快照，比较实际字段，变化时更新单调版本。先在样例里验证，暂不让公共接口承诺自动追踪任意 Java 状态。

## 四、哪些资源可以共用，哪些必须隔开

| 参考实现 | 源码中的做法 | 建议 |
|---|---|---|
| Elementa 与 UniversalCraft | [临时纹理](https://github.com/EssentialGG/Elementa/blob/54bef9fc59648c44529ddd49d82d3216f2f437d6/src/main/kotlin/gg/essential/elementa/renderer/impl/TemporaryTexturesCache.kt#L13-L59) 按面积查找后再核宽高，限制过度分配，区分本帧已用与可借用。[后处理实例](https://github.com/EssentialGG/Elementa/blob/54bef9fc59648c44529ddd49d82d3216f2f437d6/src/main/kotlin/gg/essential/elementa/renderer/impl/PostProcessingRendererCache.kt#L7-L48) 按工厂分组。[URenderPass](https://github.com/EssentialGG/UniversalCraft/blob/81984cb5fb1af5fc076b2a510ce6a226e69792c0/src/main/kotlin/gg/essential/universal/render/URenderPass.kt#L5-L25) 隔离管线、裁剪、纹理与绘制调用 | 把短命的滤波中间纹理与长期保留的前景分账。先统计创建、复用、峰值和等待，再决定是否加池。不可仅按大小复用不同格式、采样数或仍被 MC 读取的资源 |
| ModernUI-MC | [UI 线程结束录制](https://github.com/BloCamLimb/ModernUI-MC/blob/4724428a0be612accbc596025e2620ab3e6522fb/common/src/main/java/icyllis/modernui/mc/UIManager.java#L1352-L1369) 后有锁和等待，[渲染端接收记录并提交](https://github.com/BloCamLimb/ModernUI-MC/blob/4724428a0be612accbc596025e2620ab3e6522fb/common/src/main/java/icyllis/modernui/mc/UIManager.java#L917-L940)。[文本引擎](https://github.com/BloCamLimb/ModernUI-MC/blob/4724428a0be612accbc596025e2620ab3e6522fb/common/src/main/java/icyllis/modernui/mc/text/TextLayoutEngine.java#L236-L255) 分开管理字符串、组件和格式化布局，并[清理缓存](https://github.com/BloCamLimb/ModernUI-MC/blob/4724428a0be612accbc596025e2620ab3e6522fb/common/src/main/java/icyllis/modernui/mc/text/TextLayoutEngine.java#L1324-L1340) | AC 长消息先消除重复测量和排版。需要后台工作时先传不可变数据和资源版本，丢弃过期结果。现有借用帧、Canvas 和 GL 上下文继续留在合法线程。跨线程会引入等待和输入时序成本 |
| BlackSkija | [GlGpuProfiler](https://github.com/DreamcastERA1/BlackSkija/blob/5ee38f1eb88f8ea08cf21be6112c3ef876abf6d8/platform/shared/src/main/kotlin/org/blackaddons/blackskija/backend/gl/GlGpuProfiler.kt#L11-L62) 限制查询数，稍后检查可用性，复用查询对象 | 现有 [JFR](../platforms/shared/src/main/java/com/atom/lib/client/render/LayerDiagnostics.java) 能解释层生命周期。可选 GPU 计时应检查能力和外部查询占用，取不到就标缺样。GL 3.2、Vulkan 等不能套用 GL 3.3 的每个入口 |

临时池最容易误用。为防止一张纹理有两个写入者，先限定为同设备、同格式和同用途，只让已明确退役的临时面重新入池。池中大面承载小内容时必须传有效范围、清理边缘、限制采样。帧号递增不能替代消费结束信号。预算不足时缩小可选缓存范围，保留直画和原有资源所有权。

### 模糊应该由谁调度

- [RmlUi RenderInterface](https://github.com/mikke89/RmlUi/blob/8f7729032e65c6c805c13c432f8f8e27d492f1f8/Include/RmlUi/Core/RenderInterface.h#L38-L137) 把几何编译、绘制、释放与图层、滤镜接口分开。[ElementEffects](https://github.com/mikke89/RmlUi/blob/8f7729032e65c6c805c13c432f8f8e27d492f1f8/Source/Core/ElementEffects.cpp#L237-L279) 先扩大背景采样区域，为滤波保留边缘，最后只把需要显示的区域合成回去。可以让多个具有相同背景来源的相邻玻璃面板共用处理结果。
- mica 的 [Vulkan 毛玻璃](https://github.com/tylerkenyon/mica/blob/0647418aa85b12109a3598828b4e3a89288d3066/src/client/java/dev/technix/mica/internal/backend/vulkan/FrostedGlassRenderer.java#L288-L344) 先缩放场景，再调度多次计算并切换资源状态，[渲染入口](https://github.com/tylerkenyon/mica/blob/0647418aa85b12109a3598828b4e3a89288d3066/src/client/java/dev/technix/mica/internal/ImGuiRenderer.java#L241-L253) 把结果纹理交给 UI。值得参考的是按阶段准备和传递纹理。缩小分辨率会改变细线、边缘和亮度，不能当作无损提速。
- Vellum 的 [McCanvas](https://github.com/MaxLeiter/vellum/blob/2c2e99b3215d422815b282e78855449a92d652b9/common/src/main/java/dev/vellum/mod/client/render/McCanvas.java#L250-L286) 对适合的圆角、描边和阴影走专门的形状通道，遇到不支持的组合再用通常路径。这类局部材质更适合留在 Skija 里，必要时试 SkSL。世界背景捕获、跨 pass 的中间资源及合成顺序仍由具体后端管理。

[AtomLib BackdropRenderer](../platforms/shared/src/main/java/com/atom/lib/client/render/backdrop/BackdropRenderer.java#L23) 已有局部捕获、扩大边界、同一快照同半径复用。**下一项有意义的试验是一次捕获服务两个面板。** 例如同一阶段相邻的聊天输入框和候选提示，共用一块带边界的背景，分别做圆角和颜色合成。若第二层需要看到第一层、原版内容插在中间、采样网格变化或两块相距太远，仍分开处理。比较扩大后面积、实际滤波次数和整帧，核对零 Alpha 有色背景、边缘、非整数缩放及 UI 自身不能进入背景。已有 [SkSL 模糊试验](evidence/2026-12-13-atomlib-011/README.md) 留有像素差异，保留现行 GL 路径。

## 五、成熟 UI 库应该替开发者解决什么

### 1. 直接指出为什么重画

owo-ui 在 [OwoUIAdapter](https://github.com/wisp-forest/owo-lib/blob/1fb7971326ba945b5a2a9cf7985c451136dfdbbc/src/main/java/io/wispforest/owo/ui/core/OwoUIAdapter.java#L184-L195) 中绘制组件检查器。[UIModelLoader](https://github.com/wisp-forest/owo-lib/blob/1fb7971326ba945b5a2a9cf7985c451136dfdbbc/src/main/java/io/wispforest/owo/ui/parsing/UIModelLoader.java#L45-L70) 按具体模型尝试开发期重载，错误可追踪，失败可回到预加载版本。LDLib2 的 [ModularUI](https://github.com/Low-Drag-MC/LDLib2/blob/58a2be092438707b802933c0c749ded57fb8f5e0/src/main/java/com/lowdragmc/lowdraglib2/gui/ui/ModularUI.java#L622-L663) 追踪样式与布局反复失效，并提供[悬停选择与调试覆盖层](https://github.com/Low-Drag-MC/LDLib2/blob/58a2be092438707b802933c0c749ded57fb8f5e0/src/main/java/com/lowdragmc/lowdraglib2/gui/ui/ModularUI.java#L1716-L1725)。

建议把现有前端契约检查、布局快照和 JFR 串起来。先做一个开发模式下可选的只读检查器，悬停一层时显示如下信息。业务原因由宿主主动给出，未知时只显示库真正观察到的原因。

| 看到的现象 | 应能回答的问题 | 数据来源 |
|---|---|---|
| 图层每帧重画 | 改了文字、字体、裁剪，还是误把时钟放进版本 | 库已有 revision 和重画事件。字段级差异需要样例补充 |
| 明明没改内容，仍重新创建 | 重载、预算逐出、纹理仍被借用，还是设备暂不可用 | 关联宿主与图层实例、资源代次、分配和释放事件 |
| 看得到却点不到 | 显示帧、命中框、裁剪、缩放和模态焦点是否一致 | UiSession 最后成功绘制的 PresentationFrame，不能另算一套几何 |
| 某宿主拖慢整帧 | 是重排、反复开桥、处理面积过大、读回，还是等待 | 按宿主分组记录。未接入的第三方读回和 GPU 时长显示未知 |

面板自身不参与被观测层的失效判定。默认关闭，不记录聊天正文、图片或用户路径。先在离线记录上做一页报告，也能验证这些信息是否真的有用。

### 2. 从固定高度列表走向可变高度

[VirtualCollection](../ui/src/main/java/com/atom/lib/controls/VirtualCollection.java#L11) 已经有定高表格、网格、可见范围和换数据后的锚点。LDLib2 的 [VirtualScrollerView](https://github.com/Low-Drag-MC/LDLib2/blob/58a2be092438707b802933c0c749ded57fb8f5e0/src/main/java/com/lowdragmc/lowdraglib2/gui/ui/elements/VirtualScrollerView.java#L151-L222) 维护可见区及额外预取范围，实测后修正行高。[VirtualHeightIndex](https://github.com/Low-Drag-MC/LDLib2/blob/58a2be092438707b802933c0c749ded57fb8f5e0/src/main/java/com/lowdragmc/lowdraglib2/gui/ui/elements/VirtualHeightIndex.java#L40-L120) 用估计高度加树状数组维护累计偏差，再按偏移查找可见行。

建议用多行聊天记录做可选实验。先以消息 ID 和首个可见行内偏移保存阅读位置，图片晚到或字体回退改变高度后，按同一条消息恢复位置。位于末尾时保留跟随新消息的既有规则。宽度、字体和密度变化使旧测量失效。选中、按下、焦点绑定稳定 ID，避免复用行后误触。固定尺寸卡片继续走简单路径。先核对 AC 自身历史列表实现，再决定是否需要公共控件。

### 3. 让前端能换写法，不改变底层渲染契约

| 方案 | 从作者输入到像素 | 对 AtomLib 的意义 |
|---|---|---|
| Pane | [PaneMarkup](https://github.com/EthRocky/Pane/blob/459537f2d18c0f940e0ce774dccfe4dffa8aaf16/src/main/java/net/ethrocky/pane/markup/PaneMarkup.java#L108-L118) 解析 PML、应用 PSS，生成 Window。[PaneScreen](https://github.com/EthRocky/Pane/blob/459537f2d18c0f940e0ce774dccfe4dffa8aaf16/src/main/java/net/ethrocky/pane/runtime/PaneScreen.java#L120-L140) 在根节点失效时重排并绘制组件。另有[文件监听](https://github.com/EthRocky/Pane/blob/459537f2d18c0f940e0ce774dccfe4dffa8aaf16/src/main/java/net/ethrocky/pane/markup/PaneMarkup.java#L37-L65) | 最轻的试验。仅为已有控件增加一种构造方式，保留 Java、Yoga、主题、命中和 Skija。先做一张设置页，验证热重载失败仍保留上一份有效页面与焦点 |
| Vellum | [DocumentDriver](https://github.com/MaxLeiter/vellum/blob/2c2e99b3215d422815b282e78855449a92d652b9/common/src/main/java/dev/vellum/mod/client/DocumentDriver.java#L283-L302) 将文档交给 Canvas，McCanvas 落到 MC 图形操作。[PageNarrator](https://github.com/MaxLeiter/vellum/blob/2c2e99b3215d422815b282e78855449a92d652b9/common/src/main/java/dev/vellum/mod/client/PageNarrator.java#L72-L94) 对接焦点、悬停与位置朗读 | 比模板更深的一条路线。文档状态、事件、排版和脚本本身都需要维护。优先借鉴叙述器、预览和等待页面稳定的设计 |
| RmlUi | 宿主实现上文的几何、纹理、图层和滤镜接口 | 可以借鉴渲染接口设计。直接集成还需协调第二套布局、输入、文字和原生包 |
| MCEF | [MCEFBrowser](https://github.com/CinemaMod/mcef/blob/564dd1b2337babc8719d63efbfb38ab70bbe1109/common/src/main/java/com/cinemamod/mcef/MCEFBrowser.java#L205-L225) 收到 ByteBuffer 和脏矩形，[MCEFRenderer](https://github.com/CinemaMod/mcef/blob/564dd1b2337babc8719d63efbfb38ab70bbe1109/common/src/main/java/com/cinemamod/mcef/MCEFRenderer.java#L60-L74) 做整图或区域上传 | 可确认该路径有 CPU 像素上传。仅凭这些代码无法断定浏览器此前是否先从 GPU 读回 |
| Graphene | [上传器](https://github.com/trethore/graphene/blob/2071b8285ed9a161fed90c841d208a28a6341939/packages/fabric-shared/src/main/java/io/github/trethore/graphene/fabric/internal/browser/AbstractGrapheneBrowserFrameUploader.java#L12-L24) 跳过已传帧，转换区域像素。[上传计划](https://github.com/trethore/graphene/blob/2071b8285ed9a161fed90c841d208a28a6341939/packages/common/src/main/java/io/github/trethore/graphene/internal/browser/GrapheneFrameUploadPlanner.java#L15-L50) 遇到丢帧、区域过多或范围过大改传整图 | 很值得借鉴的是增量更新的正确性。跨过中间版本后，最后一帧的脏矩形不足以恢复缺失内容。若有完整快照就全量刷新，否则先请求完整帧 |
| FerricOxide | Windows 离屏[采集回调](https://github.com/Anvil-Dev/FerricOxide/blob/af4e55fb1b8da4f60cc6b632a9cfaca191319738/rust/src/offscreen.rs#L395-L435) 复制到 D3D11 staging，映射读数据并转换通道。[OffscreenWebView](https://github.com/Anvil-Dev/FerricOxide/blob/af4e55fb1b8da4f60cc6b632a9cfaca191319738/src/main/java/dev/anvilcraft/oxide/ferric/webui/OffscreenWebView.java#L67-L92) 取出新帧，[显示管理器](https://github.com/Anvil-Dev/FerricOxide/blob/af4e55fb1b8da4f60cc6b632a9cfaca191319738/src/main/java/dev/anvilcraft/oxide/ferric/client/display/WebDisplayManager.java#L292-L317) 调用 [WebDisplayTexture](https://github.com/Anvil-Dev/FerricOxide/blob/af4e55fb1b8da4f60cc6b632a9cfaca191319738/src/main/java/dev/anvilcraft/oxide/ferric/client/display/WebDisplayTexture.java#L36-L44) 再将 ByteBuffer 写回游戏纹理 | 这条离屏显示路径存在 GPU → CPU → GPU。使用系统 WebView 仍要逐段检查像素传递。不能由此推断它的所有显示方式或所有 WebView 都会这样做 |

**若诉求是页面好写，选原生控件模板试验。** 只支持明确列出的属性和事件，错误给出文件与节点，不承诺浏览器 CSS 兼容。若必须运行现成网页应用，再独立评估浏览器适配。先证明目标设备上如何共享纹理、同步读写、处理透明度、焦点与输入法、离线运行和更新。网页能力不作为常驻 HUD 的默认依赖。

## 六、建议按这个顺序验证

以下只列下一轮的选择，不改变 0.11.0 验收口径。

| 顺序 | 最小可见成果 | 判断是否继续 |
|---|---|---|
| 1 · 分层示例 | 在现有示例增加移动光标、选区、底板与可操作控件，能切直画、分层、零预算。旧端和现代预约各一条真实入口 | 先检查视觉顺序、透明度、点击、键盘、缩放、重载、关屏、双宿主和逐出恢复。再看整帧、重画次数、首个可见结果和长帧 |
| 2 · 宿主试验 | AC 选静止消息段，光标、悬停、滚动、物品和动画按原顺序更新。FF 选预览纹理交接，分开计照片处理、提色、预览与导出 | AC 先看已有缓存命中与重复绘制，收益有限就保留旧路。FF 核对照片配色、透明边界、保存结果及每次读回原因。两个宿主都需要的代码再考虑进库 |
| 3 · 检查器与失效提示 | 用第 1、2 项的真实记录解释一次复用、一次业务变更、一次预算不足和一次错误命中 | 开发者能分清重排、重画、复制、回读与提交。调试关闭后无需保留逐帧业务快照 |
| 4 · 按需求选扩展 | 长列表优先变高虚拟化，设置页优先模板热重载，玻璃密集页优先共用背景捕获 | 仅用有对应问题的页面对照。无法保证正确性或增加成本却无明显整体收益时，维持现有路径 |

**宿主边界已复核。** AtomChat `4fc9b158` 的 `shared/fabric-26x/.../VulkanRetainedTextHud.java` 依然有独立实验开关，不能把它当作所有用户已走的新路径。Framefolio `8f034db` 加当前工作区中，`PhotoPipeline.java:29` 返回 `target.read()`，`CardRenderer.java:65–84` 有照片缓存和 CPU 缩图提色。仅替换最外层合成无法消除内部读回。先保留原缩图、取色和导出语义，验证仅展示的结果能否留在 GPU。上轮[真实消费者记录](evidence/2026-12-13-atomlib-011/candidate/README.md)仅作历史背景，本轮没有重跑两款游戏宿主。

**优先级结论。** 先让宿主用很少的代码正确复用一块内容，再让它看得见为什么没复用。这样即使不同模组选择 Java 直画、模板或各自的 UI 框架，都能受益于同一套设备管理、层次、资源复用和诊断。

## 七、ApricityUI 和 FF 草稿转换实验

[补充报告](html-native-research.md)核对了 ApricityUI 的原生元素、脚本与 WebView 路径。以 FF 实际精修稿验证开发期提取、Java 端动画插值、Skija GPU 与 GLSL 合成，并将 FF 的 Yoga 布局单独对照。可在[逐帧比较页](evidence/2026-12-13-html-native/index.html)选择静态、翻页或开关，拖动时间和分界线查看。范围和已知差异见[实验记录](evidence/2026-12-13-html-native/README.md)。
