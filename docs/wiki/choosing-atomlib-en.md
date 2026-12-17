# Choosing an AtomLib rendering path

Use the matching development archive and client mod for your loader and Minecraft version. The 0.11.0 candidate lets you adopt these features independently. The host owns its UI, data, input, actions and lifetime.

| Goal | Reuse | Host work |
| --- | --- | --- |
| A new page with stable foreground regions | PageRenderer keeps a Yoga engine, compares inputs and manages GPU layers | Declare persistent regions, immutable inputs and pure painters. Forward events and close the page |
| Continuous animation | Use plan.draw for the moving part or draw through RenderHost | Advance the clock outside the cached painter. Keep stable artwork separate |
| Your own layout, controls or compositor | Keep them. Use RenderHost, GpuLayer or PaintCache individually | Control invalidation and sampling order. Use drawGlTarget for owned GL targets |
| Shared interaction and appearance | HostDesign for definitions, AppearanceSession per window | Define roles and motion. Custom painters may read the design snapshot directly |

Sharing a bridge provides context reuse and state protection. A stable page region can also skip repainting. Installing the mod alone cannot infer the dependencies of arbitrary drawing code. Rapidly changing content may be faster to draw directly. You do not need to register global state or give up your renderer.

## First screen checklist

1. Do not bundle Skija or Yoga again. Wait for native services to be AVAILABLE. On the render thread call MinecraftRenderBridge.openHost. Existing get() clients can keep their entry point.
2. One bridge owns the native Minecraft context, including offscreen use. Do not construct another SkijaRenderBridge or DirectContext. Close your own pages, layers, targets and RenderHost. Never shut down the platform singleton.
3. Flush the underlying Minecraft batches, check capabilities and choose a legal destination. Reserve the appropriate layer in modern GUI versions. Vulkan must not issue raw OpenGL. Never retain a borrowed frame or canvas.
4. Cache local, pure foregrounds only. Supply text, colors and resource versions by value. Run updates outside paint callbacks. Composite visible regions each frame without pixel readback.
5. Apply RenderCheckPlugin to the client module. Run ./gradlew atomlibRenderGuide -PatomlibGuideLanguage=en to read this guide and ./gradlew atomlibRenderCheck for compiled classes. Add a pre-launch task for direct IDE runs. Test reloads and multi-mod setups too.

## Examples and profiling

Standalone starters cover all eight targets. Only the optional atomlibstarter mod binds O to the animation demo. AtomLib alone adds no key or screen. Example B has both pipelineScreen and manual screen entry points. Example A demonstrates controls. See docs/wiki/page-pipeline-en.md, render-check-en.md and performance-panel-en.md. Compare stable, changing and zero-budget states. Verify pixels before comparing timings. Bridge events do not measure host work outside the bridge.
