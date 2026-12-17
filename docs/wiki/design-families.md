# 宿主定义、UI 族群与局部视觉验收

0.11.0 本地候选。宿主可以为自己的全部窗口提供一套定义。建议一个模组创建一个 `HostDesign`，由每个窗口独立创建 `AppearanceSession`、控件与 Yoga 引擎。需要多套相互独立的外观时，在同一个模组内也可以创建多个 HostDesign。名字只在各自的定义里解析。不要再通过旧的全局 `Design.host` 或 `Design.rippleSink` 传递新窗口的样式、声音或点击。

## 从一套定义开始

可运行代码见仓库中的 `examples/a/src/main/java/com/atom/example/a/FamilyRecipe.java`。Fabric 1.21.1 示例在原生服务可用后调用 `ExampleClient.familyScreen(host)`。从浏览器提取的页面脚本不参与游戏运行。

```java
var host = new HostDesign(FamilyRecipe.theme(false));
// 屏幕创建时传入同一宿主的定义，控件和输入状态独立。
var window = new FamilyRecipe(runtime, host);
// 已打开的窗口在下一次新帧采样时切换。
host.publish(FamilyRecipe.theme(true));
```

| 层级 | 管理的数据 | 实际用途 |
|---|---|---|
| DesignSystem | 按语义命名的颜色、材质、动效和 UI 族群 | 缺失引用在构造时拒绝，映射防御性复制。可按需查询颜色或材质直接绘制 |
| UiFamily | 容器表面、响应式布局、角色到按钮、开关、滑块和分段选择的映射 | 同一个页面的确认、警告或导航入口可以绑定不同角色。多个族群可复用同一组值 |
| ControlFamily | 普通与选中表面、前景、强调色、字体、字号、内边距、最小高度、间距及动效名 | 使用现有 ActionButton 的鼠标、按键、图标槽和焦点逻辑。Switch 和 Slider 补充轨道与滑块的尺寸和颜色，Segments 指定选项样式与间距 |
| MotionFamily | hover、press、travel、tint 四个独立时钟与贝塞尔曲线 | 默认开关移动 250 ms、底色 160 ms。目标反转从当前值继续。窗口关闭动效时立即到位，不在其他窗口传播 |
| SurfaceStyle | 顺时针四角、实色或线性渐变、内边框、有序的内外阴影 | 渲染到普通 Canvas，clip 回调只在当前作用域生效，无全局着色器状态 |

主动为按钮指定合适的语义角色，尤其是危险操作。族群按钮以设计定义的颜色为准。带旧字符串图标的模型与 disclosure 保留旧控件入口，族群按钮使用 `button.icon(...)`。直接用旧构造器创建的控件可与族群控件混排，仍走原有皮肤。新接口不修改旧控件默认值，不自动将所有 AC 业务组件移入库。

### 接入滑块和分段选择

保留四参数 `UiFamily` 构造器。使用新控件时，在原有按钮和开关映射后增加两张角色表。下面的 `row` 和 `option` 都是 `ControlFamily`，`rail` 和 `thumb` 是本宿主已注册的颜色名。

```java
var prefs = new UiFamily("paper", layout, actions, switches,
    Map.of("volume", new ControlFamily.Slider(row, 4, 16, "rail", "thumb")),
    Map.of("mode", new ControlFamily.Segments(option, 6)));
```

把 `prefs` 放进 `DesignSystem` 的族群映射并以 `"prefs"` 命名。窗口绑定该定义后，传入现有的 `SliderEvents` 和选中回调。

```java
var volume = window.slider("prefs", "volume", new NodeId("volume"),
    new SliderModel("音量", "音乐", 25, 0, 100, 5, true),
    v -> Math.round(v) + "%", events);
var mode = window.segmentedChoice("prefs", "mode", new NodeId("mode"),
    new ChoiceModel(List.of(new ChoiceModel.Option("a", "本地", true),
                            new ChoiceModel.Option("b", "共享", true)), "a"), onChange);
var controls = new ArrayList<Control>();
controls.add(volume);
controls.addAll(mode.controls());
window.input().setControls(controls);
```

滑块轨道高 4、滑块直径 16，已滑过的部分使用行强调色。拖动预览、提交、取消继续由 `SliderEvents` 处理。分段选择按原顺序连续注册全部选项，`frame.render(...)` 自动等宽横排，间距为 6。宿主接受选择后调用 `mode.update(...)`，选项 ID 和次序保持不变。自行排版时只把 `mode.node(style)` 放进布局树一次。换主题尺寸后重新排版，轨道命中和拖动行程跟随新帧的几何。

### 帧、坐标和所有权

1. `window.design(host)` 绑定定义。用 `window.action(...)` 或 `window.toggle(...)` 创建稳定实例，注册进 `window.input().setControls(...)`。模型改变时调用 update。回调、焦点、文字编辑、弹窗及动画进度只属于本窗口。控件不能搬到别的窗口，即便两个窗口共享定义。所属窗口自己的组合弹窗可以使用它们。
2. 以 `try (var frame = window.beginFrame(time, viewport))` 固定一次设计快照。同一帧号重复绘制不重读新发布的值。`frame.design()` 也可供自绘使用。预览获得一份独立的发布入口，仍借用原 TextService，不能比拥有字体的窗口活得更久。发布新映射时，保留正在使用的族群与角色名，或同步更换对应控件。
3. 简单页面用 `frame.render(canvas, family, rootId, layoutEngine)` 自动测量并绘制，返回实际呈现的 PresentationFrame，输入路由使用同一份几何。复杂界面可在帧内用 `frame.group(...)`、`control.node(...)`、`frame.paint(...)`。变更尺寸、字体和内容后应重新排版。复用旧几何时文字会更新，但它仍受旧边界限制。按键和鼠标事件由宿主转发，窗口退出要关闭自己的资源。
4. `ResponsiveLayout` 规则按声明顺序匹配逻辑视口的宽和高上限，包含等号。只有明确给出的方向、内边距和间距会替换上一条，窄屏与矮屏可以同时生效。规则的空字段表示沿用。`LeafMeasure.ByValue` 是可选按值比较，同 revision 的新文案也能使 Yoga 重测。普通叶节点的原有版本语义保持不变。
5. `MotionTimeline.builder().at("entry", 0, .4, 0, 1, new CubicBezier(.32,.72,0,1))` 支持 CSS 风格时间曲线。x 控制点限于 0–1，y 可超调。按钮和开关会把绘制权重限制在 0–1。需要物理弹簧或时间轴反向时继续使用 SpringAnim、MotionTimeline.Player。

## 从 CSS 阴影到原生材质

```java
import static com.atom.lib.design.material.SurfaceStyle.*;

var tab = new SurfaceStyle(new Solid(0xfffffdf5), new Corners(8,8,0,0),
    new Border(1,0xffa6ae95), java.util.List.of(
        new Shadow(0,-3,6,0,0x12354426,false),
        new Shadow(0,3,0,0,0xff779567,true)));
tab.paint(canvas, bounds);
```

阴影参数依次是横纵偏移、模糊半径、扩展、直通 ARGB 和是否内阴影。模糊按 CSS 半径换算为 Skia sigma，阴影列表第一项在最上层。线性渐变 0 度向上，90 度向右。示例页签的下边框由纸页遮盖。皮面内阴影与纸页投影属于不同表面，顺序为皮面、页签、纸页。浏览器的具体采样、字体及驱动仍会造成差异。

## 复用纯绘制内容

先确认内容有足够多的复用帧。需要自动判断相等时，使用 `RenderHost.createPaintCache` 并显式提供不可变输入。无需计算自己的 revision 或只比哈希。

```java
record Paper(SurfaceStyle style, long sourceVersion) {}
// 屏幕持有，在绘制回调外创建。这里宽高固定为物理像素。
var cache = host.<Paper>createPaintCache("paper", 320, 160,
    (c,s) -> s.style().paint(c, new Rect(0,0,320,160)));
var paper = new Paper(style, sourceVersion);
cache.prepare(paper);
host.drawMain((canvas,frame) -> {
    cache.drawInto(frame,paper,0,0);
    // 在此继续绘制动态内容和交互控件。
});
```

示例 drawMain 适用旧版主目标。现代端在正确预约的 GUI 层回调内 drawInto。[平台与生命周期](gpu-layers.md)。新层重画时临时录制 Picture 以处理在 prepare 后、呈现前被逐出的情况。`LAYER` 复用 GPU 结果，`REPLAY` 回放本次已录指令，`DIRECT` 在没有可用准备时直接绘制独立组。实际异常不会再次写目标。没有被绘制的已录指令可能保留到替换、失效、重载或关闭，GPU 像素预算不涵盖临时指令。关闭时先 cache，再 host。

缓存键必须包含全部会改变像素的值，包括资源代次、比例和采样相位。闭包不能暗中读取变化中的模型、借图、当前帧 Canvas 或设备句柄。不能把整段 UiSession.paint、事件消费、焦点刷新或动效推进录进缓存。每帧变化的内容直接画，避免额外录制和离屏提交。

## 视觉检查

仓库 `tools/html-native/live_inspector.js` 可以在可信草稿的 DevTools 控制台执行。移动指针看盒子、字体栈、内阴影、变换与动效，Alt 单击标记控件，Alt+F 暂停检查器，Esc 退出。选中后在退出前调用 `window[Symbol.for('atomlib.draft-inspector')].snapshot()` 导出物理像素矩形。该数据对应当前视口截图，不能直接用于整页滚动截图。采集参照前先移除覆盖层。

`tools/html-native/inspect_pixels.py` 生成可离线打开的局部对照报告。输出带完整输入图、坐标和颜色，只用于本地调试，数据有隐私时不要分享。可按布局边缘、指定区域或自动排名窗口检查。不要对齐、移动、缩放或丢弃不利像素来追分。对不同语言、按钮文案、系统控件或真实世界背景，分别说明可比较的区域。先比相同输入下浏览器自身的重复帧，再比较原生输出。

## 从草稿导出材质和过渡

将 `tools/html-native/live_inspector.js` 在可信草稿的开发者控制台执行。Alt 单击选中区域后，执行下行获取按选中顺序排列的配方。

~~~js
window[Symbol.for('atomlib.draft-inspector')].recipes()
~~~

每条记录的 `surface` 是 Java 表达式，使用 `import com.atom.lib.design.material.SurfaceStyle;` 和 `import static com.atom.lib.design.material.SurfaceStyle.*;`。过渡保留 CSS 属性、时长和延迟，曲线使用 `com.atom.lib.motion.CubicBezier`。尺寸取计算样式的 CSS 像素，另用 snapshot() 取物理像素外框。采用宿主的逻辑坐标和缩放，避免重复乘像素比。

支持 sRGB 实色、部分不透明线性渐变、圆形像素圆角、四边一致的实线和多层盒阴影。配方不含文本、伪元素、纹理、布局和交互。遇到不支持的组成部分会在 `warnings` 说明原因，保留 `parts` 中能解析的部分并将 `surface` 设为 null。例如仅三面描边的页签要显式决定如何绘制底边。单独的组变换、透明度和背景范围也可能需要再处理。对照原稿检查关键边缘、不同状态与过渡中间帧。
