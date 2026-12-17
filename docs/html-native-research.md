# HTML 草稿怎样转成 AtomLib 原生 UI

2026-12-13 · [拖动与慢放](evidence/2026-12-13-html-native/index.html) · [实验记录与复现](evidence/2026-12-13-html-native/README.md) · [下一阶段方案](superpowers/plans/2026-12-13-html-native.md) · [前置库对照](ui-rendering-libraries.md)

**可行，建议把 HTML 当开发期设计源。** 浏览器负责解析草稿、计算样式和提供视觉参照。需要带入游戏的是可编辑的布局约束、图形、文字、资源和动效参数。游戏事件、数据、焦点与生命周期继续走原生实现。用真实 Framefolio 精修稿，已经独立跑通静态绘制、部分布局求解、两种动画和 GPU 合成。没有证据表明所有 CSS 效果在所有机器上都能逐像素相同。

| 本轮问题 | 实测答案 | 不能外推的范围 |
|---|---|---|
| 原来的 90% 是上限吗 | FF 历史最低 90.373%，新实验的设置卡片区域最低 99.955% | 抽取的是一个组件区域。新版 FF 整个界面没有重测 |
| 位置和大小能原生求解吗 | 六种窗口、四页，FF 的原生外框配合 CSS 参数生成的设置卡片与控件共核对 600 个坐标或尺寸值，找到一个 13 px 的断点问题 | 控件尺寸含浏览器解析后的字体与固有宽度，布局验证和绘图验证是两条独立试验 |
| 曲线与中间帧能还原吗 | 同时刻比对，翻页区域 30 张最低 95.665%，开关局部 36 张最低 99.197%，最大位置差 0.00278 px 以内 | 两种窗口下的图库 → 选项、F2 开关往返。其余动效仅复核旧版记录 |
| 是否依赖游戏内浏览器 | 原生回放只读场景数据和原图材质，不执行页面脚本 | 开发期需要浏览器。这个工具针对 FF，未实现通用网页解析、响应式引擎或脚本运行时 |

## ApricityUI 为什么可以很小

[项目介绍](https://modrinth.com/mod/apricityui) 的体积说法有历史依据。实下载四个公开 JAR，逐一核对 Modrinth 的字节数与 SHA-512。[核对记录](evidence/2026-12-13-html-native/apricity.json)列出附件、加载器、摘要和源码快照。

| 版本与加载器 | JAR 字节 |
|---|---:|
| [1.0.0 Forge](https://modrinth.com/mod/apricityui/version/1blNivZ6) | 911,031 |
| [1.0.0 NeoForge 1.21.1](https://modrinth.com/mod/apricityui/version/4OFPirLJ) | 935,947 |
| [1.3.2 Lite Fabric 1.21.1](https://modrinth.com/mod/apricityui/version/1xAPo8jl) | 2,215,693 |
| [1.3.2 Fabric 1.21.1](https://modrinth.com/mod/apricityui/version/FTnwS5uv) | 2,875,177 |

JAR 大小不包括游戏、系统组件、另装依赖或运行时显存。两个 Fabric 样本中均有 Windows x64 WebView DLL。以下源码来自 snow 的固定快照 `f9a9ec9`，与这四个发行文件分开核查，没有把当前实现倒推到 1.0.0。

- [HTML 入口](https://github.com/Tower-of-Sighs/AUI/blob/f9a9ec95083f78c3d4749b0329f5c6d74ae0aab5/common/src/main/java/com/sighs/apricityui/parser/HTML.java#L154)、[CSS 解析](https://github.com/Tower-of-Sighs/AUI/blob/f9a9ec95083f78c3d4749b0329f5c6d74ae0aab5/common/src/main/java/com/sighs/apricityui/parser/CSS.java#L28)及[计算样式](https://github.com/Tower-of-Sighs/AUI/blob/f9a9ec95083f78c3d4749b0329f5c6d74ae0aab5/common/src/main/java/com/sighs/apricityui/style/ComputedStyleResolver.java#L13)自成一套。[iframe 文档](https://github.com/Tower-of-Sighs/AUI/blob/f9a9ec95083f78c3d4749b0329f5c6d74ae0aab5/docs/en/guide/webview.md#L3)把需要浏览器的场景分开交给系统 WebView。只为制作设置卡片，没有必要在游戏内重做这两套能力。
- [NeoForge 1.21.1 脚本选择](https://github.com/Tower-of-Sighs/AUI/blob/f9a9ec95083f78c3d4749b0329f5c6d74ae0aab5/targets/neoforge-1.21.1/src/main/java/com/sighs/apricityui/script/ScriptRuntimeSupport.java#L35)会探测 KubeJS、兼容 Rhino，缺少两者时跳过页面脚本。[Fabric 1.21.1 构建](https://github.com/Tower-of-Sighs/AUI/blob/f9a9ec95083f78c3d4749b0329f5c6d74ae0aab5/targets/fabric-1.21.1/build.gradle#L72)也注明了脚本服务的不同情况。不能根据一个包的大小推断任一端都内置完整网页能力。
- [CommittedGeometry](https://github.com/Tower-of-Sighs/AUI/blob/f9a9ec95083f78c3d4749b0329f5c6d74ae0aab5/common/src/main/java/com/sighs/apricityui/render/CommittedGeometry.java#L18)和[HitTestCache](https://github.com/Tower-of-Sighs/AUI/blob/f9a9ec95083f78c3d4749b0329f5c6d74ae0aab5/common/src/main/java/com/sighs/apricityui/render/HitTestCache.java#L53)共享已提交几何。将来把 HTML 元素映射为原生控件时，交互命中要跟随实际显示帧的裁剪、滚动和变换。
- [ScreenDocumentCache](https://github.com/Tower-of-Sighs/AUI/blob/f9a9ec95083f78c3d4749b0329f5c6d74ae0aab5/common/src/main/java/com/sighs/apricityui/render/ScreenDocumentCache.java#L57)将内容版本、刷新代次、尺寸和缩放纳入键。还会[检查文字是否画全](https://github.com/Tower-of-Sighs/AUI/blob/f9a9ec95083f78c3d4749b0329f5c6d74ae0aab5/common/src/main/java/com/sighs/apricityui/render/ScreenDocumentCache.java#L105)以及[限制可缓存元素与样式](https://github.com/Tower-of-Sighs/AUI/blob/f9a9ec95083f78c3d4749b0329f5c6d74ae0aab5/common/src/main/java/com/sighs/apricityui/render/ScreenDocumentCache.java#L136)。值得借鉴的是拒绝不安全复用，特别是字体或异步图片未就绪的时候。

## FF 还原误差来自哪里

[历史复算](evidence/2026-12-13-html-native/history.json)使用 FF 原网页的 `.app` 矩形，RGB 三通道、不移动、不缩放。两个已存档的版本各 19 张，38 个值与记录完全一致。最低是 667×375 的图库。将相同两张图按原始节点定位，照片画布约 97.22%，搜索框约 75.40%，第三个导航按钮约 69.46%。区域重叠且各自独立计分，不能按分数相加分摊责任。

用相同**局部矩形**、相同历史网页图片，把旧 FF 客户端与本次原生探针对照。关掉“减少动态效果”时的局部结果如下。最新浏览器重拍和历史网页存在少量像素差异，所以专门把新输出也对回了旧网页图片。

| 窗口 | 设置区域尺寸 | 旧游戏对旧 HTML | 本轮探针对旧 HTML |
|---|---|---:|---:|
| 1440×900 | 768×420 | 94.773% | 99.982% |
| 800×600 | 764×359 | 92.337% | 99.979% |
| 375×812 | 351×358 | 87.184% | 99.972% |
| 667×375 | 631×265 | 91.752% | 99.956% |

这是**还原方法的对照**。原游戏有 Noto Sans SC、游戏专属入口和真实数据，本次探针按网页的内容、Windows 字体与控件样式绘制。提升无法归因于替换 AtomLib 版本。513×719、1187×807 是原四种尺寸调整完成后增测的两个窗口。

### 静态图形

- 逐层提取边框、背景、内外阴影、文字、箭头、虚线和伪元素。纸纹独立来自 CSS 的 160×160 SVG，照片来自原 JPEG。局部背景要保留纹理原点，圆角、边框和阴影要遵守相同的盒模型和覆盖顺序。
- 细节也会大幅改变 SSIM。最初 1 px 虚线用等长实线与间隔，整行反复错位。改用当前草稿的短间隔和余数分布，校准字形抗锯齿与基线，设置卡片局部由初轮约 96%–98% 提升至本轮范围。并非所有浏览器都采用相同的虚线与字体策略。
- 667 短窗口底部露出工作区圆角后的下层背景。当前工作区采用矩形近似，局部最大通道差 206。1187 下部分半像素控件也有差异。没有删掉这些区域。整图高分与逐像素一致是两种判断。

### 布局

[布局试验](evidence/2026-12-13-html-native/layout/layout-errors.json)从 FF 当前工作区编译 `AlbumLayout` 和 `LayoutEngine`，使用 AtomLib 0.11.0 候选的 Yoga。Java 进程只读视口及样式约束，独立求解四页主体、制作台工具栏和托盘，以及新增的设置卡片、五行与五个控件。未将网页 x、y 写回 Yoga。样式中的控件宽高包含浏览器已解析的固有尺寸。绘图探针仍使用 DOM 的已布局几何，尚未让这棵 Yoga 树接管整份绘图指令。

600 个值中 589 个完全一致，9 个差值不超过 0.000031 px，另 2 个来自同一个问题。513×719 同时命中窄屏和矮屏，FF 的 `AlbumLayout.java` 先选窄屏固定高 147.5，网页的托盘为 134.5，顶部因此高了 13 px。把内边距、标题、条带、边框、图高、间距和文字行高分别提取，按生效值相加为 `10 + 26 + 14 + 8 + 2 + 52 + 3 + 19.5`。在独立 Yoga 对照里，六种尺寸的[托盘 24 个值](evidence/2026-12-13-html-native/layout/derived-dock.json)均一致。FF 现有产品仍保留原行为。

### 动画与动效

[历史 15 项](evidence/2026-12-13-html-native/ff-motion.json)以原评分器复算，最低 99.233% 是换版式。这是运动轨迹和时间分数。新实验另外比较了真实 HTML 和 GPU 渲染的中间帧。

1. 开发时点击真实页面，读取 Web Animations 和 CSS transition 的起止值、时长、延迟、缓动、变换原点。浏览器暂停时钟后按时刻取样。Java 看不到浏览器中间帧或中间轨迹。
2. [MotionTimeline](../core/src/main/java/com/atom/lib/motion/MotionTimeline.java) 负责统一时钟与延迟。试验代码求解三次贝塞尔的时间分量再取进度。翻页含 490 ms 页边、延迟 45 ms 的 440 ms 透视移动、延迟 75 ms 的 400 ms 卡片进入。静态旧图库和新卡片先在 GPU 建图，回放时裁剪旧页、绘制渐变页边、投影新页、按组处理透明度。F2 开关的滑块 250 ms，颜色 160 ms，往返各 9 个时刻。
3. 只画新页时，375 宽、120 ms 的整块对照只有 48.228%。补上原图裁切与二次缩放、旋转卡片、图库装饰、旧页裁剪和渐变后，同一张参照达到 97.228%。[初轮诊断](evidence/2026-12-13-html-native/motion/before.json)与[最终每帧记录](evidence/2026-12-13-html-native/motion/results.json)均保留。最终统计使用**整块对照区域**，另存的可见子区域指标只供诊断。
4. 新旧页交接不能只看运动参数。起始帧[照片内部抽样](evidence/2026-12-13-html-native/motion/photo-region.json)两种宽度均超过 99.93%。按整幅 SSIM 差值图定位，375 宽约 70% 的差异量集中于上方工具栏，1440 宽约 81% 集中于右侧导入卡片一带。文字、虚线、胶带剪裁、按钮图标和材质仍有简化。FF 的旧图库图形与资源部分采用手写适配，尚无任意 SVG、任意 CSS 的一键翻译器。

## 值得产品化的边界

开发期从草稿抽出能解释的样式、约束和动效，附带浏览器参照、来源节点和当前不支持的效果。运行期用已有 Yoga、UiSession、MotionTimeline、RenderHost 与 GpuLayer。布局负责尺寸变化，事件负责触发和取消，时间线负责采样，绘制只消费当帧状态。输入和焦点不能跟着静态像素缓存跳过。

本次由 GPU Skija 绘制文字、几何、渐变、阴影和变换，GLSL 走正式预乘合成。原始照片解码与纸纹准备允许 CPU → GPU。仅为对比在最终目标读回，读回结果没有再上传。内层材质可继续试 SkSL，实时世界背景交给有明确来源和阶段的后端。不会为了展示混合而把普通圆角逐一搬到 GLSL。

**本轮证明了针对真实页面做开发期转换的可行性。** 尚未把通用转换器、交互动效播放器或浏览器带进正式游戏。下一步优先把同一棵布局树连到绘图与命中，用真实可变数据、缩放和中断验证这条链路，再决定公开 API。
