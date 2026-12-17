# Standard pages and regional redraw

The 0.11.0 page renderer is optional. A host can keep its own layout, cache and GLSL pipeline or use the standard renderer for part of a screen. See [Integration choices](choosing-atomlib-en.md).

## Start with the examples

After native preparation, open `ExampleClient.pipelineScreen(8L << 20)` in the Fabric 1.21.1 [example B](../../examples/b/1.21.1-fabric/src/main/java/com/atom/example/b/fabric/ExampleClient.java). Click the switch. Pass zero to compare uncached drawing. The original `screen(budget)` demonstrates manual layer management.

[TrailScreen](../../examples/b/1.21.1-fabric/src/main/java/com/atom/example/b/fabric/TrailScreen.java) caches the map and the switch separately. The route is drawn directly between them. With space for both, switching the route redraws the switch while reusing the map. For continuous motion and pause, see the [standalone starter](../../templates/README_EN.md).

## Wiring

1. Apply [RenderCheckPlugin](render-check-en.md) to the client project. Open one RenderHost per window on the render thread. Set a budget in base RGBA8 bytes. Create the page and its region handles once. Each page owns its Yoga engine. The host owns interaction, models and animation clocks.
2. Create regions with stable layout node IDs. Local painter coordinates start at the upper left in logical units. Bounds must include any visible shadows. Painters should only read immutable inputs and stable resources.
3. Sample input and advance animations outside paint callbacks. Flush any Minecraft batches meant to appear underneath. Call prepare outside drawing. Keep the returned PresentationFrame for hit testing after successful presentation.
4. Use drawMain only if directMain is available. For a custom offscreen target, call drawInto from a drawGlTarget callback. Use a reserved GUI layer and its draw callback on modern platforms. The destination is in physical pixels. The page applies Viewport.pixelsPerUnit once.
5. Close the page on the render thread, then the RenderHost and resources. Hosts also release their remaining pages. Never close the platform singleton.

~~~java
var host = MinecraftRenderBridge.openHost("my_mod", 8L << 20);
var page = host.createPageRenderer("settings");
var panel = page.<Integer>region(new NodeId("panel"), (canvas, bounds, argb) -> {
    SurfaceStyle.solid(argb, 8).paint(canvas, bounds);
});

// Each frame, on a direct main target
var shown = page.prepare(tree, viewport, plan -> {
    plan.region(panel, currentColor);
    plan.draw((canvas, frame) -> drawLiveOverlay(canvas, frame));
});
page.drawMain();
~~~

## Invalidation and limits

- Include text, colors, image and font versions, and every other paint input in an immutable value. Never mutate a published snapshot. Measurement changes still follow the LeafMeasure and measureRevision contract.
- Unchanged Yoga snapshots and viewports reuse presentation geometry. Moving an unchanged region by whole physical pixels may reuse it. Size, density, visible extent and sampling phase matter. Hard clip edges are snapped in destination pixels, keeping the fractional content offset.
- A region belongs to one page. Declare a handle at most once per plan. Drawing follows declaration order. Hidden, detached or fully clipped regions release storage. No occlusion is inferred from overlaps.
- A page first keeps regions that still fit. Overflow draws directly. Other pages in the same host can still compete for the budget. Reloads invalidate earlier content. Prepare again after a failure instead of drawing an incomplete plan.
- Each region is an isolated transparent group, including fallback. Drawing primitives directly over an existing background can round differently. Use dynamic drawing for destination-dependent blends. Borrowed frames, canvases and textures must never escape a callback.
- A hit skips repainting the foreground. Visible layers still need composition every frame. Avoid a layer per glyph, line or changing value. A 304 by 144 region at scale two uses 700416 base bytes before driver overhead. Compare output and profile both steady and changing states with the [performance panel](performance-panel-en.md).

## Batching consecutive pages

For direct main drawing, prepare all pages from one host outside the paint callback, flush vanilla batches and call `host.drawPages(background, overlay)`. Both pages share one state capture, restore and main submission. Regional redraws still happen during preparation. Keep `page.drawMain()` for a single page.

Batch only consecutive pages at the same depth and destination. Split at vanilla draws, target changes or external GL state changes. Foreign, unprepared or closed pages fail before painting. An exception stops subsequent pages without rolling back earlier draws. GUI texture hosts can call each `page.drawInto(frame)` in order within one reserved drawing callback.

Each resident OpenGL layer borrows a Skija image on first sampling and keeps it across frames while its content is unchanged. Submission tracking remains per frame. Before repaint, eviction or disposal, the layer resolves pending reads and closes its view. Reload still requires repaint. Hosts must continue to revise changing pixel inputs. First allocation uses single-level immutable texture storage on OpenGL 4.2 or later and retains the existing path on older versions. Single-page hosts need no changes. See the [game comparison](../evidence/2026-12-17-layer-view/README_EN.md).
