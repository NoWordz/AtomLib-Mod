# 共享渲染桥与 GPU 图层

0.11.0 起，MC 内的每个页面或功能可以独立打开 `RenderHost`，按自己的内容决定何时重画。多个宿主共用平台桥，互不关闭对方的资源。仍可使用已有的 `MinecraftRenderBridge.get()` 回调。**同一个游戏上下文不要再 new SkijaRenderBridge，也不要关闭平台单例。** 第二座 AtomLib 桥会在第一次使用时遇到所有权异常，即使两边使用不同 FBO。

新工程先启用[开发期接入检查与分阶段计时](render-check.md)。

新页面可直接使用[标准页面与自动失效](page-pipeline.md)。已有自绘方案时，继续用下方入口组合需要的功能。

## 先选绘制路径

| 场景 | 建议入口 | 生命周期 |
| --- | --- | --- |
| 1.20.1 / 1.21.1 的普通动态界面 | 先提交应当出现在下面的 MC 批次，再调用 `host.drawMain` | 同一目标连续绘制尽量放进同一个回调 |
| 已有自己的离屏 GL 目标 | `host.drawGlTarget` | 宿主保留所有权，重建或删除前 `releaseGlTarget` |
| 相同内容反复显示 | `layer.update` 生成局部前景。已有 Skija 帧用 `drawInto`，在 GL 回调外可选 `compositeGl` | 保留层，更新内容版本。每帧都变时优先直画 |
| 1.21.11 与 26.x 的原版 GUI 层 | 在正确层次调用 `GuiTextureLayer.reserve`，随后用 `draw`，在其回调内 `drawInto` | 纹理保持到 MC 消费结束。Vulkan 不可调用裸 GL 接口 |

原生服务为 AVAILABLE 后在渲染线程创建宿主，检查 `host.capabilities()`。设备尚未可用时推迟。旧四端允许主目标直画。现代四端用 GUI 预约层。是否能用外部 GL 目标或独立合成分别看 glTarget 与 compositeGl。能力不代表当前帧一定允许插入绘制。

## 每个页面一份，按有效区域分配

下例是独立的绘制对象，供已启用 directMain 的页面持有。尺寸是物理像素。8 MiB 是示例预算，传 0 可验证直接绘制回退。绘制前由宿主完成原版批次提交，关屏时在同一渲染线程关闭对象。

```java
import com.atom.lib.client.render.*;
import io.github.humbleui.skija.Canvas;
import java.util.function.Consumer;

final class PanelLayer implements AutoCloseable {
    private final RenderHost host = MinecraftRenderBridge.openHost("sample", 8L << 20);
    private final GpuLayer panel = host.createLayer("panel", 568, 300);

    void render(long revision, int x, int y, Consumer<Canvas> paint) {
        LayerUpdate result = panel.update(revision, paint);
        host.drawMain((canvas, frame) -> {
            if (result.status() != LayerUpdate.Status.UNAVAILABLE && panel.isReady(revision)) {
                panel.drawInto(frame, x, y, 1f);
                return;
            }
            int saved = canvas.save();
            try {
                canvas.translate(x, y);
                canvas.clipRect(io.github.humbleui.types.Rect.makeWH(568, 300));
                paint.accept(canvas);
            } finally {
                canvas.restoreToCount(saved);
            }
        });
    }

    public void close() {
        try (host; panel) { }
    }
}
```

- paint 用局部坐标绘制完整的前景，不能读取旧底图，不能在回调内用 clear 覆盖主目标。层重画时库已清透明。回退到直画时应保留相同的局部裁剪和变换。需要组透明度时按组处理，不能给每个图元各乘一次透明度。
- `REDRAWN` 表示已重画并提交，`REUSED` 命中时不会执行 paint，`UNAVAILABLE` 通过 reason 给出不可用原因。另一个层的分配可能逐出本层，呈现前调用 `isReady(revision)`，它不固定内存。过期后调用 drawInto 会报错。
- 内容、字号、主题、图像、采样相位、密度或裁剪改变时更新 revision。位置变化不影响栅格时可以只改合成参数。图层尺寸变化要关闭并重建。资源重载后重新 update。带实时世界背景的成品不要当静态前景保留。
- 预算按每层宽 × 高 × 4 字节核算基础 RGBA8 存储，独立于 Skia、驱动和其他附件开销。优先逐出本宿主可安全退役的最久未用层。层关闭后不能再使用。两个同名宿主也有独立生命周期。
- 帧、Canvas、DirectContext 都是同步借用。不要带出回调、转交其他线程或把借图录进延迟回放的 Picture。宿主保留的是 GpuLayer。update、invalidate、close、compositeGl 都要在绘制回调外安排。绘制或提交抛错时不发布新层，不盲目重复写入目标。

## 外部目标与 GLSL

将宿主创建的非默认、单采样、完整的 RGBA8 二维纹理 FBO 描述为 `new FramebufferTarget(identity, fbo, texture, width, height)`。使用稳定的 identity 对象，颜色附件为 level 0、COLOR_ATTACHMENT0，绘制缓冲 0 指向该附件，stencil 为 0 或 8 位。Skia 使用 BOTTOM_LEFT 原点，传入尺寸为实际像素。

1. 以 `host.drawGlTarget(target, generation, painter)` 同步在该目标上绘制，generation 从非负数开始。调用成功后再由宿主采样，变换或交给 MC。即使回调失败也要在销毁前释放借用。
2. 清理时先 `host.releaseGlTarget(identity, generation)`，再由宿主删除或更换附件。重建后增加 generation，不能仅凭复用的 GL 名推断为同一资源。库不会替你删除自有 FBO。
3. 对已准备好的独立前景，`layer.compositeGl(target, bounds, opacity)` 可在 GL 3.2 及以上进行一次局部预乘叠加。bounds 为 `com.atom.lib.geometry.Rect`，左上原点，整数物理坐标，与层等大。保留已有 scissor，不可同源同目标。透明度在 0 到 1 之间。需要旋转或缩放时用目标帧的 Canvas 变换或宿主合成器。
4. 返回 DRAWN 才表示已画。SKIPPED 不写目标，先看 reason。空覆盖或完全透明无需重画；不可用时可在合法的 Skija 回调内检查 isReady 再画，或直接重绘局部内容。后端恢复后重新检查能力与版本。不要用 glReadPixels 或 Image.readPixels 绕回 CPU 再上传。

## 分层和诊断

`GuiTextureLayer.reserve` 的普通前景按预乘 Alpha 叠加。已包含宿主颜色的层使用 `reserveReplacement`，在对应阶段 `copyMainColor` 后绘制，以替换方式提交。只处理一次背景。不能在 GUI 准备阶段把未经更新的背景缓存到下一帧。图层自身的透明清屏和原版预留槽位分别由宿主与平台合同决定。参考[现代 GUI 示例](../../platforms/shared/src/renderProbe/java/com/atom/lib/probe/ReservedMarker.java)的预约、借用、释放。测试中的不可用断言用于暴露失败，游戏宿主应按原因选择回退。

通过 JFR 按需启用 `com.atomlib.GlBridgePass`、`com.atomlib.GlStateCapture` 和 `com.atomlib.GpuLayer`，查看宿主、目标切换、提交结果、层的创建、复用、失效及释放。事件默认关闭。耗时是 CPU 侧记录，不直接代表 GPU 执行时间，也无法统计第三方的所有 GL 传输。

可编译的 Fabric 1.21.1 示例包含[直画页面](../../examples/a/1.21.1-fabric/src/main/java/com/atom/example/a/fabric/ExampleClient.java)与[局部缓存及回退](../../examples/b/1.21.1-fabric/src/main/java/com/atom/example/b/fabric/ExampleClient.java)。需要模糊世界背景时另看[背景磨砂](backdrop.md)。
