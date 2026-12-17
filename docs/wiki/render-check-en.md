# Host integration and profiling

Use one bridge per native Minecraft context, including offscreen drawing. Keep your own framebuffers and rendering logic. [Review integration choices](choosing-atomlib-en.md) before choosing a pipeline.

## Enable checks

Merge this Groovy buildscript block before plugins in the actual Java client project. Use the matching unpacked Maven input. Cache ASM 9.9 with the same Gradle version before working offline. These are build dependencies only. Do not bundle them in the mod.

~~~groovy
buildscript {
    repositories {
        maven { url = uri('/absolute/path/to/extracted-atomlib-input') }
        mavenCentral()
    }
    dependencies {
        classpath 'com.atom.lib:atomlib-frontend-checker:0.11.0'
        classpath 'org.ow2.asm:asm:9.9'
    }
}
// Keep existing plugins and game dependencies
apply plugin: com.atom.lib.frontend.checker.RenderCheckPlugin
atomlibRenderCheck { strict.set(true) }
~~~

Run `./gradlew atomlibRenderGuide -PatomlibGuideLanguage=en` even before adding sources. Run `./gradlew atomlibRenderCheck` for compiled main and client classes. The plugin also attaches to check, jar and runClient. A direct IDE launch or compileJava alone bypasses these tasks. Add the check to launch preparations and CI.

| Code | Review |
| --- | --- |
| AL001 | Private bridge construction. Use MinecraftRenderBridge.openHost or get |
| AL002 | Platform shutdown. Close only owned leases and resources |
| AL003 | Private GL context. Borrow the frame context for Minecraft drawing |
| AL101 and AL102 | Manual target wrapping and submission. Review ordering and lifetime before removing a submit |
| AL103 | Pixel reads. Distinguish exports, decoding and warmup from render-loop transfers |

The optional strict setting rejects risk codes AL001 through AL003, missing explicit inputs and empty inspections. Other codes are hints. Add custom production source sets with `hostClasses.from(sourceSets.hud.output.classesDirs)`. Inspect a standalone archive with `hostClasses.setFrom(files('host.jar'))`. Apply the plugin separately per module. Reflection, nested dependencies, runtime injection, native calls and indirect interface dispatch can escape detection. Exercise resize, reload, cross-window interaction and mod coexistence.

## Profiling

The [performance panel](performance-panel-en.md) separates hosts, bridge operations and page callbacks. For text output use `java tools/render/RenderReport.java recording.jfr`. Check state capture and restore, target switches, repeated submissions, cache reasons and work inside painters. A slow callback may be waiting on the driver. Compare the same visuals and operation with a fixed input before assigning ownership. Choose the [standard page](page-pipeline-en.md) or keep a custom renderer.
