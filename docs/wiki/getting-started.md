# Getting started

[Choose your rendering path](choosing-atomlib-en.md) · [Standard page and regional redraw](page-pipeline-en.md) · Run `./gradlew atomlibRenderGuide -PatomlibGuideLanguage=en` after applying RenderCheckPlugin.

**0.11.0 candidate** — [Check host bytecode before runClient](render-check-en.md). Use the matching candidate Maven input for the checker. The older released inputs below do not include this plugin.

Download the JAR that matches your Minecraft version and loader. Add it to the host's `mods/` folder. [Compatibility and installation](../../README_EN.md#compatibility) · [Releases](https://github.com/NoWordz/AtomLib-Mod/releases)

For development, use the matching local Maven archive:

| Target | Maven archive |
| --- | --- |
| Forge 1.20.1, Fabric 1.21.1, NeoForge 1.21.1 | [Original Maven input](https://github.com/NoWordz/AtomLib-Mod/releases/download/v0.8.0/atomlib-input-0.8.0.zip) |
| Fabric 1.21.11, 26.1.2, 26.2, 26.3 | [Fabric ports Maven input](https://github.com/NoWordz/AtomLib-Mod/releases/download/v0.8.0/atomlib-fabric-ports-input-0.8.0.zip) |

For lowered dependency minimums on the main branch, use the [Fabric compatibility Maven input](https://github.com/NoWordz/AtomLib-Mod/releases/download/v0.8.0/atomlib-fabric-compat-input-0.8.0.zip). Keep the original input when reproducing an existing release.

Extract the ZIP and point Gradle at its extraction directory. If building from source, use `build/test-maven`. Select the coordinate for your target, for example:

```groovy
repositories { maven { url = uri('/absolute/path/to/extracted-atomlib-input') }
             mavenCentral() }
dependencies {
    // Fabric: modImplementation; Forge/NeoForge: implementation
    implementation 'com.atom.lib:atomlib-1.20.1-forge:0.8.0'
}
```

## Client natives

Open the runtime from client code after `NativePreparation.status().state()`
reports `AVAILABLE`. Use `NativePreparationScreen.whenReady(parent, factory)`
to defer creating a screen until Skija and Yoga are ready.

Keep the official dependency names and versions visible to loaders. Never publish a
custom suffix on shared Java dependencies. Keep Yoga 3.3.3 on both 1.20.1 targets:
Android launchers can replace Minecraft’s LWJGL core. Prepare Android files before
initializing Skija JNI. If a transfer fails, reuse an already loaded binding only
when Yoga is ready; a rejected offline import must still report its error.

AtomLib uses upstream Skija 0.143.18, with no backend selector. Windows includes
both Windows native architectures and ICU. Android bundles Yoga. For downloaded
Skija JARs, AUTO tries Aliyun, Maven Central, then the HumbleUI GitHub release.
On Linux and macOS, Yoga uses Aliyun, Maven Central, then a verified desktop ZIP
from GitHub. Use `atomlib.natives.source=offline` for local files only.

On Android only, when the launcher specifies a GL library, AtomLib tries to
route its own newly loaded Skija GL/EGL imports through that library before
creating a context. Host-owned libraries are left alone. An unsupported provider
is logged and leaves Skija on its default GL interface. A failed page update
stops preparation and requires a restart.

Open **AtomLib native libraries** on the title screen to retry or import a
package. On macOS and Linux, choose the release ZIP for your OS and JVM
architecture. Fabric 26.1.2 and 26.2 share the Fabric 26.1.2 ZIP, and Fabric
26.3 has its own. On Android, select the matching `skija-android-*-0.143.18.jar`
without extracting it. On Windows, retry extraction or import an intact installation JAR of the same version.
`mirror` limits downloads to mirrors. `central` selects Maven Central and
does not use GitHub.

## Runtime and rendering

Register a font supplied by the host for priority, and call `registerDefaults()`
so text renders CJK out of the box
through the bundled subsetted Noto Sans SC (GB2312-complete hanzi, kana,
Latin-1 supplement, punctuation and kaomoji symbols; emoji, Hangul words and
GBK extensions are intentionally excluded). Host fonts win: the bundled faces
join the fallback chain behind whatever the host set. The charset contract and
the regeneration workflow live in `tools/default-font-charset.txt` and
`tools/subset_default_font.py`.

```java
try (var runtime = AtomLibRuntime.open("example");
     var fonts = new FontRegistry(runtime);
     var text = new TextService(fonts);
     var layout = new YogaLayoutEngine()) {
    var body = new FontId("host.body");
    fonts.register(body, FontSource.file(hostFontPath));
    fonts.registerDefaults(); // appended behind your own fallbacks

    LayoutTree tree = buildHostTree(text, body);
    var frame = PresentationFrame.create(
        tree, layout.layout(tree, viewport), viewport,
        Map.of(), new PresentationFrame.Offset(0, 0));
}
```

`YogaLayoutEngine` is single-threaded: create, lay out, paint and close it on
the same thread. `LayoutTree` uses stable `NodeId` identities; changing a
node's children or measurement callback updates only the affected native
subtree. `PresentationFrame` is immutable and supplies border, content and hit
rectangles plus clipping for painting and hit testing.

For 0.11.0 use the matching 0.11.0 Maven input or local build. The older
archives above predate this API. Open a [render host](gpu-layers.md) on the
render thread through `MinecraftRenderBridge.openHost(modId, maxLayerBytes)`.
Close your lease when the feature ends. Never create a second SkijaRenderBridge
on the game context or close the shared Minecraft bridge. Keep offscreen
targets and content revisions local to the feature.

On 1.20.1 and 1.21.1, flush pending vanilla batches before drawing to the main
target. On newer GUI pipelines reserve a GuiTextureLayer at the correct
stratum. Existing `MinecraftRenderBridge.get()` callers remain supported.
Keep raw GL outside Skija callbacks. For CPU previews use `RenderSession`
and `Surface.makeRasterN32Premul` directly.

The two integration examples in `examples/a` and `examples/b` show the two
supported paths. Example A uses the optional design package (`UiTokens`,
`SkiaDraw`, `UiCards`). Example B builds a Yoga layout and paints it with a raw
Skija `Canvas`. The optional local controls and settings shell are documented
separately in [controls.md](controls.md).

The common Java bytecode targets 17. Forge runs on 17; Fabric and NeoForge run
on 21. Hosts must keep Minecraft's existing LWJGL version and must not compile
or bundle a second Skija runtime into their own artifact.
