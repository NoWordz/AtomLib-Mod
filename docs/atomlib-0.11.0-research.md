# AtomLib 0.11.0 调研｜多宿主共存与 GPU 合成

2026-12-13 · 供选型和排期使用。基线为 AtomLib `14c5c0a`（0.10.0-hotfix）、AtomChat `4fc9b158`（下称 AC，1.2.0 后的 main）和 Framefolio（下称 FF，`8f034db` 加本机工作区）。前四节记录实施前基线。已落地的 0.11.0 接口与验证以[候选验收](evidence/2026-12-13-atomlib-011/candidate/README.md)为准。

**推荐先把“两个独立模组同装，默认能安全共用 GPU，且能看懂成本”做成 0.11.0 的卖点。** 不同宿主可以直画、离屏或交给 MC 分层合成。共享上下文管理、采样时序和资源生命周期要统一。让开发者拿到渲染能力，业务模型、界面树和视觉风格仍由开发者选择。

| 这轮问题 | 结论 | 对应检查 |
| --- | --- | --- |
| 1. Skija、SkSL、GLSL 怎么混用 | 按输入已经在哪里和输出要去哪里分工。现有画布内优先 Skia，独立背景抓取和现成纹理合成保留专用路径 | [四尺寸两进程实验](evidence/2026-12-13-atomlib-011/README.md)，像素等价检查有失败 |
| 2. 私有桥和离屏冲突 | 保留单一所有者，允许不同目标。不要静默接管陌生桥 | [争用与恢复探针](evidence/2026-12-13-atomlib-011/owner.txt)、FF 原堆栈、AC 历史 |
| 3. 宿主如何得到优化 | 代码提供默认接法和生命周期，文档解释不变量和失效条件，诊断解释运行为何退化 | 对照两个宿主、现有 Wiki、桥、Yoga、文字及检查工具 |
| 4. 与同类库拉开差距 | 优先协作渲染、调试、组件与输入体验。声明式模板和网页嵌入分别评估 | 对照两个 Skija 项目、owo-ui、LDLib2、RmlUi、MCEF |

## 先分清 AC 的三件事

| 问题 | 谁决定 | 对 AC 的含义 |
| --- | --- | --- |
| Skija 调用哪个 GL 函数地址 | 创建 DirectContext 时的函数解析器 | 0.10.0 默认借 MC 所用 LWJGL 的地址。底层仍是驱动。旧版使用 Skija 默认接口，也在当前原生 GL 上下文中绘制 |
| 像素落在哪 | 当前绘制所包装的 FBO、附件或 Skia 自建 Surface | 可以是 MC 主目标、模组私有目标、HUD 行图集。MC 主目标本身也可能是离屏 FBO，这里“直画”特指不额外做一张宿主整屏贴图 |
| 什么时候上屏、在谁上面 | 游戏 GUI 阶段和宿主提交方式 | 可以直接写主目标，也可以先生成纹理，按 HUD、屏幕、遮罩等原版层次合成。两者都可能使用同一套函数地址 |

**时间线。** AC 首个 MVP `51b8fca6`（8 月 21 日）的 `src/main/java/com/atom/chat/render/SkiaGraphics.java` 已取 `getFramebuffer().fbo`，再经 `BackendRenderTarget.makeGL` 包装；9 月 12 日 `7b79f766` 的 Fabric 1.21.1 也如此。10 月 30 日 `dd635d15` 已有 `MinecraftRenderBridge.get().drawFrame`。11 月 29 日 `65bb9d29` 的 1.21.11 移植后另有分层路线，如今该端 `FrameTail` 默认 LAYERS，按 activeLayer 选择纹理层或 drawFrame。AC 1.2.0 的 1.21.1 仍可创建私有墨迹 Surface。不同日期、不同版本、不同层的“离屏”可以同时成立。

核过 AtomLib `0bcd2d0..14c5c0a`，Fabric 1.21.1 的 [MinecraftRenderBridge](../platforms/1.21.1-fabric/src/main/java/com/atom/lib/client/render/MinecraftRenderBridge.java) 无差异。变化在 [ensureContext](../platforms/shared/src/main/java/com/atom/lib/client/render/SkijaRenderBridge.java#L394) 和 [原生解析](../platforms/shared/src/skijaHostGl/java/com/atom/lib/client/render/SkijaGlEntrypoints.java)，旧版已有 OWNERS 互斥。关闭新解析器也能复现争用。**0.10.0 没有把 AC 切换成由 MC 重新绘制 UI。**

## 1. 先追像素，再追 CPU 时间

理想的常规显示路径如下。箭头表示数据依赖，不要求每一步独立提交。

```text
CPU  逻辑、输入、布局、失效判断、录制与提交命令
                  ↓ 参数 / 首次必要资源上传
GPU  世界颜色 → 在正确阶段截取需要的区域 → 滤波 ─┐
     字形、图片 → Skia 绘制变化的内容 → 缓存纹理 ─┼→ 按 MC 顺序合成 → 显示
     已有静态层 → 只更新位置、透明度等参数 ───────┘
```

正常绘制不应为换后端而把纹理变成 Java 像素数组。**CPU 墙钟包含 Java/JNI、状态保护、命令构造和驱动等待。** glGet 查询状态可能花时间，flush/submit 负责推进命令，它们本身不表示像素读回。GPU 纹理快照可能有 GPU 内部复制，不能把零读回写成零拷贝。一次 1920×1080 RGBA8 整图读回再上传，逻辑载荷约 15.82 MiB，60 次/秒约 949 MiB/s，另有等待依赖。此为算例，非当前游戏实测流量。

### 哪些地方真的经过 CPU 像素

| 入口 | 实际路径及触发条件 | 推荐处理 |
| --- | --- | --- |
| AtomLib [BackdropRenderer](../platforms/shared/src/main/java/com/atom/lib/client/render/backdrop/BackdropRenderer.java#L21) | 区域 glBlitFramebuffer → 两张私有纹理交替四轮 → 圆角合成。检查到的实现没有业务像素读回 | 保持 GPU 内完成。背景未变化前提必须明确，不能让两宿主误用同一旧帧 |
| AC 1.21.1 普通 HUD | `ChatHudRasterCache` 优先用兼容 Surface，拿不到时有 CPU raster 后备。快捷提示 `ChatShortcutHint` 从 CPU raster 生成，`GlHudHint` 有 readPixels 与按图变化上传 | 区分 CPU 原生生成和 GPU 回读。只凭 readPixels 字样无法确定来源 |
| AC 实验原生 HUD | `ChatHudRenderer:324–341,798–805` 需先启用 `atomchat.experimental.nativeChatHud` 并符合内容、动画、透明度等条件。未启用 `nativeChatHudGpuInk` 的准备分支可经 `NativeChatHud:222,226,266,400` 读 Bitmap 再上传；源为 GPU 行时构成往返 | 只把 GPU 图集路线列为推广候选。未命中走原有绘制，记录原因。不能把实验分支说成默认每帧读回 |
| AC 1.21.1 原版字形 | `ChatHudRenderer:351`、`AtomChatScreen:3263` → `NativeFontRenderer.prepare` → `NativeGlyphRaster.prepare`。请求到未准备的原版字形时上传临时纹理，glReadPixels 后创建 CPU Image，后续 GPU 绘制可能再次上传。已准备的字形跳过 | 单列冷字形、字体重载和淘汰重建。试借用有效图集区域或在 GPU 拷到自有页，保留彩色与单通道字形的差异。先测触发频率 |
| FF 绘制卡册 | `WorkspacePainter:35–78` 在内容失效或编辑时重画，借共享 context 包装自己的 FBO，提交后 GLSL 合成；静止命中时跳过整册重画 | 这是共享桥与离屏共存的参考。编辑器还有原版输入框，必须保留其绘制顺序 |
| FF 照片与成品 | `PhotoPipeline:29` → `GlTarget.read` → `CardRenderer:70–82` 的 CPU 提色和 NanoVG 上传，缓存未命中时确有往返。另有 `CardRenderer:116` 的成品 readPremultiplied | 将仅预览的结果作为 GPU 纹理交给下一层，导出才取完整像素。提色若仍需 CPU，须复现旧缩图、颜色、取整，再只取所需数据。不能直接改掉配色语义 |

这里是调用链核对，没有对 AC/FF 新做游戏逐帧追踪。对热点应同时统计读回字节、再上传字节、来源、调用点、失效原因和等待时间。异步 PBO 只能改变等待位置，连续读回再上传的依赖仍在。截图、导出、像素测试各自单列，不能混入正常显示的成绩。

### 哪些效果该用谁

[Skia 的 SkSL 说明](https://skia.org/docs/user/sksl/)解释了 RuntimeEffect 如何与坐标、裁剪、颜色和混合共同组成绘制程序。Skija 是 Java 入口；GPU Canvas 上很多普通绘制本来就会运行 GPU shader。SkSL 的子 shader 可直接采已有图像。一次 RuntimeEffect 不会自动组织多轮依赖、分配临时面或取得背后的世界。原生 GLSL 让调用者明确控制采样、FBO、混合与写掩码，同时也需要自己处理这些边界。

| 场景 | 首选 | 何时换路 |
| --- | --- | --- |
| 文字、复杂路径、裁剪、SVG、交互控件 | Skija。稳定内容复用布局、字形或局部层 | 高重复且像素内容稳定时，先把结果做成图集，再批量变换。不能为省绘制重写字体回退和字距 |
| 软阴影、局部静态图模糊 | 阴影用 MaskFilter 等形状蒙版；合法预乘图片优先 [ImageFilter.blur](https://api.skia.org/classSkImageFilters.html) 或已有 [BackdropBlur](../runtime/src/main/java/com/atom/lib/image/BackdropBlur.java) | 保持 sigma、边界模式和色域。已有 BackdropBlur 在空图或 sigma 为零时画回退色，不能当原图透传。高斯与 Kawase 不是同一效果 |
| 已在 Skia 里的壁纸、局部折射、渐变、噪声、圆角蒙版 | SkSL。偏移和混色可在同一绘制表达时，尽量与既有 pass 合并。多轮滤波复用临时面 | 需要跳到原生 GL 再跳回来时，先把切换和状态保护计入总价 |
| 1.21.1 动态世界背景、带光影的 HUD 玻璃 | 保留显式 GL 区域捕获和 GLSL。按正确阶段取源，源 Alpha 不可信时只取 RGB，目标 Alpha 按合同保留 | 已有合法、可采样、生命周期明确的 GPU 快照且可实现同样输出时，才比较 SkSL。不能直接把有色零 Alpha 当预乘图 |
| FF 整册旋转、淡入，AC 已有行图集 | 只剩纹理坐标、位置、透明度时优先现有原生批次或 MC 管线 | 如果后面已有同目标 Skia pass，比较并入该 pass 画图与另开合成的总价 |
| 26.2 / 26.3 Vulkan | 走现有 Vulkan 录制、纹理借用及 GUI 层。AC 已有 VulkanPanelBlur、KawaseBlur 与 SkSL 遮罩 | 不能在 Vulkan 帧里直接执行 GL 调用。若确实需要专用管线，另测 MC RenderPipeline 或对应后端实现 |

[Fabric 渲染说明](https://docs.fabricmc.net/develop/rendering/basic-concepts)区分准备与绘制阶段，指出 26.2 的可选 Vulkan 后端。AtomLib [26.3 适配](../platforms/26.3-fabric/src/main/java/com/atom/lib/client/render/MinecraftRenderBridge.java#L74) 也分别处理 recordFrame 和 withContext。不能把所有版本一律写成 get().drawFrame，或把桌面 GL 3.3 结果外推到 Android 包装层。

**模糊怎样少做工作。** 同一捕获时刻、源版本、坐标系、色彩和采样参数下，先把相邻卡片的采样范围外扩，再比较合并区域面积与分区总面积。能共用滤波结果时只对不同遮罩分别合成。两张相距很远的卡片合成大包围盒可能更贵。中间插了需要进入背景的 UI 就必须重新捕获。当前 BackdropSnapshot 的下一次 capture 会让上一票据失效，重复 draw 仍运行滤波，不能只复用票据就算完成优化。半宽半高仅使每轮像素约为 1/4，还要计算重采样、强度和细线损失，不能默认降质。AC 的 KawaseBlur 是五轮、含中心点，AtomLib 的 [kawase.frag](../platforms/shared/src/main/resources/assets/atomlib/shaders/backdrop/kawase.frag) 是四轮、每轮四个对角样本，两个结果不能互作验收基线。

### 为什么优化后体感仍一般

1. **入口更快不等于每帧少一次入口。** 本轮独立进程里，1080p 只多一次空 drawFrame，CPU 中位数就多约 0.21–0.39 ms，GL 中位几乎不动。直接四轮 GLSL 加前景的 GL 中位比单次 Skia 回调内四轮 SkSL 加前景短约 3–11 µs，后者的 CPU 中位却少约 63–231 µs。GL p95 有毫秒级长尾。三种尺寸直滤最大差 1，正式合成另有边缘差，严格等价失败。详见[方法、失败日志与全部样本](evidence/2026-12-13-atomlib-011/README.md)。不能据此承诺任何整帧收益。
2. **命中场景与玩家最在意的帧不同。** AC 历史候选 `0c33cfe9` 的两种顺序里，静止 HUD p95 从 0.561 / 0.633 降到 0.231 / 0.244 ms。消息到达后 250 ms 内却分别是 1.127 → 1.159、1.423 → 1.228 ms。方向反转。原记录在 AC `tools/probes/r3/gl1211-native-hud/README.md`，不代表 1.2.0 正式包，也不能把符合条件帧的命中率冒充全程命中率。
3. **跳过整段重画更有价值。** FF 12 月 12 日历史同装记录中，制作页强制重画对比正常复用，整帧中位 6.133 → 3.365 ms。只换最后一次合成时，GLSL 局部两次更快，整帧却分别为 4.510 对 4.230、4.139 对 4.200 ms。12 月 13 日历史记录还显示，反复改模板后照片处理从 9 次减到 1 次，首张预览等待仍约 425–444 ms。查 `D:/Framefolio/docs/evidence/shared-bridge/README.md` 和 `album-performance/README.md`。这些是旧实验的场景线索，本轮没有复跑这些游戏数据。

因此要把首次打开、首次出现新消息、滚动、资源重载、连续编辑、静止分别计时。优先追最慢帧在等谁，别先改掉每帧占比很小的着色器。

## 2. 对桥严格，对宿主的画法开放

FF 的 `docs/evidence/shared-bridge/before.txt` 显示，旧 WorkspacePainter 首次 drawFrame 在 SkijaRenderBridge.ensureContext 被拒绝。真实同装日志为 AC 1.2.0、FF 0.1.0、Lib 0.10.0-hotfix。当前 FF 源码已改用共享桥，仍画自己的离屏目标。历史同装记录有聊天 → 卡册 → 聊天 → 卡册 → 编辑中退出的验证。本轮[独立探针](evidence/2026-12-13-atomlib-011/OwnerProbe.java)另验证，两种函数解析方式、两种先后顺序都拒绝第二座桥，复用一座桥后交替目标、帧内包装私有目标、关闭后重新获取所有权均通过。

**这条限制属于 AtomLib 的所有权合同。** 不能推导为 OpenGL 规定一个上下文只能有一个 Java 包装器。完全绕开 AtomLib 的私有 DirectContext 或另一份类加载器内的静态表，不一定触发同一异常，仍有状态缓存失配、错误释放、绘制错层等风险。也要把 NeoForge JarJar 的依赖版本冲突与运行时上下文争用分开诊断。

| 选择 | 好处 | 代价与取舍 |
| --- | --- | --- |
| 所有宿主统一画到主目标 | 初始示例简单 | FF 旋转、缓存、原版输入框和新 MC 层次都需要额外目标，排除 |
| 放开多座桥，或让第二座偷偷代理第一座 | 旧代码看似不用改 | 先后顺序、close、invalidate、纹理归属和未提交命令无法可靠推断，排除 |
| 唯一持有者 + 多宿主借用 + 多目标 | AC、FF 可分别选择直画和离屏，生命周期有明确负责人 | 推荐。需要补齐离屏借用、平台能力查询和诊断示例 |

### 建议的最小契约

- **按设备管理，按宿主隔离。** MC 侧经平台入口取得受限能力。共享 DirectContext、状态保护和提交调度；每个宿主有自己的资源作用域、预算、失效版本与窗口状态。宿主只释放自己持有的资源。保留现有底层构造器供独立窗口与探针，先补用途和迁移说明，避免破坏已有二进制。
- **主目标与外部目标并列。** 提议在平台层提供“借用主目标”和“画到已验证的私有目标”两个明确入口，返回受限画布或可采样的帧内借用。先复用现有 [FramebufferTarget](../platforms/shared/src/main/java/com/atom/lib/client/render/FramebufferTarget.java)、[BorrowedFrame](../platforms/shared/src/main/java/com/atom/lib/client/render/BorrowedFrame.java) 和 [TextureResources](../platforms/shared/src/main/java/com/atom/lib/client/render/SkijaRenderBridge.java#L156)。1.21.1 的公开 drawFrame 当前固定取 MC 目标，FF 才需要自行包装。低层桥只缓存一个当前目标，频繁轮换会重建，先测再决定是否缓存多个包装。
- **明确阶段与有效期。** 进入之前清掉需先显示的 MC 批次。Skija 回调内只做允许的 Skija 操作。原生绘制安排在回调外，先提交生产者，再让消费者采样，不能同时读写同一附件。现有 vanillaPass 检查边界后直接执行 action，不替任意宿主保存所有状态。外部 GL 修改后要恢复驱动状态并让 Skia 获知变化。[resetContext](https://api.skia.org/classGrDirectContext.html) 会让内部状态重新发送，不能据此推断 GPU 资源全部销毁。
- **只为已知目标承诺支持。** 明确源与目的、物理尺寸、原点、采样、颜色空间、Alpha 语义和附件代次。首个 GL 方案沿用已验证的 RGBA8 二维纹理。变更尺寸、同名重建、资源重载、切世界、销毁上下文要分别处理。宿主销毁纹理必须等借用结束，不能只看 Java 回调已返回。
- **错误定位到宿主。** 新入口建议记录首个持有者、请求方、阶段与发生争用的上下文，给出正确接法。可预判的不支持能力在绘制前返回原因，由宿主选择既有实底或兼容路径。已部分写入时不能盲目重画；未知归属、线程错误、非法递归继续明确报错，避免吞掉故障。无法保证未迁移的第三方私有桥都不崩。

多宿主还存在两个不显眼的问题。[BackdropRenderer](../platforms/shared/src/main/java/com/atom/lib/client/render/backdrop/BackdropRenderer.java#L20) 的 frameId 按整个服务单调，两个 Screen 各自从 1 计数会冲突，建议让桥发放当前绘制阶段的标识。相同 frameId 不代表源内容相同。另一个是 [Wiki](wiki/backdrop.md) 所述进程级阴影缓存，单个宿主退场不能清空其他宿主还在使用的资源。

## 3. 代码兜住安全边界，文档教开发者怎么省工作

当前 [接入指南](wiki/getting-started.md)、[架构说明](wiki/architecture.md)、[控件](wiki/controls.md) 已有共享桥和所有权描述。问题是离屏用户按正常示例找不到从自有 FBO 到可合成纹理的一条完整路径。[背景页](wiki/backdrop.md) 和 [早期桥记录](render-bridge.md) 还保留 beta3、三端、早期全状态快照等历史描述。需要把当前版本支持表、独立窗口示例与游戏内示例分开。

| 已有优化 | 如何得到 | 哪些事情库无法从调用自动知道 |
| --- | --- | --- |
| 共享上下文、状态快照、纹理借用与提交后释放 | 用平台桥和对应借用入口，合并同阶段同目标的连续工作 | 两次回调之间是否有原版遮挡、背景变化、跨宿主顺序依赖 |
| [YogaLayoutEngine](../ui/src/main/java/com/atom/lib/layout/internal/YogaLayoutEngine.java#L86) 的树、节点和布局快照复用 | 保持引擎、稳定 ID 与真实 measureRevision。相同树可直接命中，等价树也可能复用 | 字体、内容、可用宽度变化是否影响测量。每帧丢弃引擎会丢失前态。[Yoga 增量布局](https://www.yogalayout.dev/docs/advanced/incremental-layout)也依赖前态和父约束 |
| [TextService](../runtime/src/main/java/com/atom/lib/text/TextService.java#L39) 布局缓存、字体代次失效 | 复用匹配字体与预算的服务 | 宿主自己的 Font、Paragraph、原版字形不会自动经过该服务 |
| [UiSession 与 PresentationFrame](wiki/sessions.md)、集合、动效 | 可选使用，绘制和输入消费同一份已成功呈现的几何 | 自绘页面的悬停、焦点、动画、皮肤和状态变化 |
| 保留静态纹理、图片和行图集 | 提议提供可选层缓存，要求宿主显式给内容版本和所有者 | 旋转整体是否只影响合成，文字亚像素相位、动态模糊、编辑光标是否必须重画 |

**让最省事的写法自然得到收益。** 建议官方给三份小而完整的宿主样例，分别覆盖普通 Screen/HUD、FF 式私有目标与整册变换、新 MC 纹理分层和后端能力选择。每份写清初始化、一次正常帧、命中后不重画、失效、异常、关屏、重载。再把其中两份装在一起，交换打开顺序。不要要求宿主把页面重写成统一组件树才能使用渲染服务。

**按风险选择约束强度。**

1. 运行时负责线程、上下文、借用范围、目标身份、释放顺序。提供不暴露全局 close 的宿主视图。底层逃生口保留给能自己证明合同的代码。
2. 开发期复用现有 `build-tools/frontend-checker` 或可选 Gradle 检查。先提示 MC 生产路径私建桥、关闭共享桥和热路径读回，指到具体调用点。区分独立预览、测试、导出，不能只搜构造器就全仓报错。现有前端契约校验不代表已经做了这些诊断。
3. 性能解释复用 [GlBridgePass](../platforms/shared/src/main/java/com/atom/lib/client/render/GlBridgeDiagnostics.java) 与 [GlStateCapture](../platforms/shared/src/main/java/com/atom/lib/client/render/GlScopeDiagnostics.java) 两类可选 JFR 事件。补宿主、层、目标代次、重画原因、提交次数、读回与上传字节。按实际可观测范围报告，外部裸 GL 若未接入应标未知。默认无须常驻全量跟踪。

## 4. 成熟 UI 库的取舍

公开资料用于对照功能范围，未跑竞品性能或兼容性测试。不能仅凭 README 的性能描述排出名次。

| 对照 | 已公开的能力 | 对 AtomLib 的启发 |
| --- | --- | --- |
| [SkijaRenderer](https://github.com/Noamm9/SkijaRenderer) | Fabric 26.1.2，提供绘制、坐标、文字与图片封装。README 提到画中画，所查源码在帧尾画到主颜色纹理，见[续研](ui-rendering-libraries.md) | 简单 HUD 要能用很少的代码画出来，先降低首次接入成本 |
| [BlackSkija](https://github.com/DreamcastERA1/BlackSkija) | 项目说明列出 Vulkan/GL、富文本、HUD 与屏幕层次 | 仅宣传双后端和抗锯齿缺乏区分度。用双宿主冲突回归、可定位的性能数据和版本覆盖建立可信度 |
| [owo-ui](https://docs.wispforest.io/owo/ui/) 与 [LDLib2](https://low-drag-mc.github.io/LowDragMC-Doc/ldlib2/ui/) | 组件、XML、开发热重载或游戏内编辑器 | 优先开发者能直接体验的预览、检查布局与命中、编辑主题和即时反馈 |
| [RmlUi](https://github.com/mikke89/RmlUi) | C++、HTML/CSS 风格子集、自己的布局和绘制指令，宿主提供渲染器 | 可作轻量文档 UI 路线参考。直接引入会增加原生维护和第二套布局、文本与事件模型 |
| [MCEF](https://github.com/CinemaMod/mcef) | 通过 Java CEF / Chromium 嵌入浏览器并准备额外二进制 | 适合真正依赖 DOM、JS、现成网页应用的宿主。仅做可选集成，先核各目标支持、启动内存、像素传输和更新责任 |

### HTML、CSS、JS 分开决策

- **只想写页面更快。** 先让现有控件、主题与 Yoga 支持本地声明式模板和开发期热重载的试验。复用现有布局与事件，明确支持的选择器、单位和样式子集，错误定位到源文件。不要承诺浏览器 CSS 或任意网页兼容。
- **想直接复用现有网页。** 独立可选浏览器适配才有完整 DOM/JS 的意义。先用真实页面验证纹理共享、DPI/IME/焦点、输入穿透、音频、崩溃恢复、下载与离线运行。若只能把每帧 CPU 位图传回 GPU，标明成本，不进入常驻 HUD。不要让远程内容默认获得游戏或文件能力。
- **想给整合包作者脚本能力。** 单独评估受限的事件和数据绑定，权限、资源预算、异常归属与版本迁移必须清晰。没有脚本需求的宿主不承担 JS 引擎。FF 用网页当设计参考也不意味着游戏里必须运行浏览器。

### 推荐顺序与验收

| 优先级 | 做什么 | 用什么判定 |
| --- | --- | --- |
| 0.11.0 首项 | 共享桥的离屏入口、所有权说明、双宿主样例和冲突定位 | 两种加载与打开顺序，主目标和私有目标交替，缩放、同名附件重建、重载、异常、单宿主退出与最终关闭。验证另一个宿主像素和 GL 状态不变 |
| 0.11.0 第二项 | 统计每个宿主的提交、像素往返和失效原因，试一条可复用 GPU 层 | AC 真实玩家消息与 FF 连续编辑各做一次。静止命中应可解释为何无需重画，普通合成不经过 CPU 像素。分开记录冷启动、首个可见结果、稳定期与 p95/p99 |
| 有数据后决定 | 复用捕获和滤波结果，尝试 SkSL 合并、GLSL 批量贴图或更小的区域 | 同一成品同一场景正反顺序，先验原始 RGBA、零 Alpha 有色背景、圆角、边缘、分数缩放、遮挡和连续帧。画面变化须单独审定。再查 CPU、GPU 时间线及整帧，不用单项均值代替 |
| 后续版本 | 组件可访问性、键盘与手柄焦点、原版叙述器、IME、字体回退、列表虚拟化与主题预览工具 | 用第三方小模组验证从空项目到可发布页面的全过程，核对真实输入、性能解释和升级迁移。已有网格、表格、会话、皮肤与契约检查优先复用 |
| 另立可选试验 | 声明式模板或浏览器适配 | 有具体宿主和真实页面，能说明新增依赖、支持矩阵和整帧代价后再选技术 |

**没有证据支持 0.11.0 直接全量替换模糊、默认打开 AC 实验 HUD、取消单桥限制或强制引入浏览器。** 上述路线是研究建议，尚无产品实现或游戏验收。本轮只做静态核对、文献对照和 Windows 单机隐藏 GL 探针；未在真实整合包、Iris、Android、Vulkan 或其他 GPU 复测。

## 5. 12 月 13 日补充结论与实施取舍

[五路对照及数据](evidence/2026-12-13-atomlib-011/presentation/README.md)补足了“离屏与 MC 合成谁快”的证据。相同 1080p 背景和 192 块固定前景，直画、每次离屏重画、先复制背景再替换的批均摊分别约 0.487、0.540、0.496 ms。静态层命中时整屏合成约 0.024 ms，局部合成约 0.005 ms。三种场景、54 次 RGBA 对照均通过。对 8 块轻界面，直画的 GL p50 为 4.4 µs，整屏缓存合成为 18.7 µs，局部合成为 2.6 µs。整屏合成可能省 CPU 却增加 GPU 工作。

1. 把离屏当作保留内容、隔离资源或满足 MC 层次的工具。每帧失效又没有层次需求时直画更简单。命中时优先只合成有效区域。裁剪减少覆盖面积，但不会自动节约已分配的整张纹理。
2. 保留现有 GPU Skija 文字、几何和局部材质绘制。GLSL 用于独立纹理合成和显式背景处理。没有必要为了某个孤立 shader 的几微秒优势切换整个管线。禁止以 CPU 读回再上传作为常规跨后端适配。
3. 这组对照是隐藏 GL 窗口中的底层路径，未覆盖 MC 调度、真实层间保护、混合负载或缓存构建成本。代表场景应分别测总成本和命中收益。微小波动如实记录，按整体体验决定是否继续优化，不更改正确性断言。后续产品实测单列，不能与这批合成探针混算。

## 6. 候选实测回看

[实施方案](superpowers/plans/2026-12-13-atomlib-0.11.0-gpu-rendering.md) · [实际消费者与计时](evidence/2026-12-13-atomlib-011/candidate/README.md)。对固定的局部前景，采用新接口后，客户端提交中位数在无光影下由 1.609 ms 降至 1.375 ms（GLSL）或 1.511 ms（Skija），Photon 下由 3.996 ms 降至 3.438 ms 或 3.443 ms。命中帧不再重画内容。每帧失效时没有稳定优势，仍建议直接画。FF 原包连续编辑的九张成品保持一致，同时仍有十次照片和预览读回。库提供可选交接能力，宿主需提供有效版本并选择复用路径。以上数据不能换算为所有玩家的帧率收益。

## 7. UI 渲染前置库续研

[15 个源码仓库对照与设计取舍](ui-rendering-libraries.md) · [指令回放、局部保留和整层重画实验](evidence/2026-12-13-ui-libraries/README.md)。同一块底板上光标每帧移动时，分开绘制静态和动态内容的收益比只把绘制过程录成 Picture 更明显。缓存范围应限于纯绘制，命中区域、焦点和动画仍要随当前帧更新。
