# Orbital Flight · AtomLib host starter

[简体中文](README.md)

This standalone client mod targets Fabric 1.21.1. Enter a world and press **O**. Press **Space** or click the bottom bar to pause and resume. **Esc** closes the screen. Opening it again starts a new orbit. Rebind the opening key under Options → Controls → Key Binds → Orbit.

## Build and run

1. Copy this entire directory, including the launcher scripts and `gradle/wrapper`. Set `JAVA_HOME` to JDK 21.
2. Unpack the AtomLib 0.11.0 Maven development archive. Point `-PatomlibRepo` at the directory directly containing `com/atom/lib`. Check for both `atomlib-1.21.1-fabric` and `atomlib-frontend-checker`. The commands below assume a sibling directory called `atomlib-maven`.
3. Run the commands from the project root. The first build needs access to Gradle, Minecraft, Fabric and other public dependencies. Add `--offline` once those dependencies are cached.

```sh
sh ./gradlew -PatomlibRepo=../atomlib-maven build
sh ./gradlew -PatomlibRepo=../atomlib-maven runClient
```

On Windows use `.\gradlew.bat "-PatomlibRepo=../atomlib-maven" build`, then replace `build` with `runClient`. This project pins Gradle 8.8, Loom 1.7.4, Yarn 1.21.1+build.3, Loader 0.16.9 and Fabric API 0.116.13+1.21.1.

Loom resolves dependencies for the development client. For a regular installation, use `build/libs/atomlibstarter-1.0.0.jar` alongside **AtomLib Fabric 1.21.1 0.11.0** and **Fabric API**. Keep the Maven archive, checker and native libraries out of the mods directory.

## How it works

- [StarterClient](src/main/java/com/niuqu/atomlibstarter/StarterClient.java) registers the key and checks native readiness on the client thread. It prompts the player to retry while preparation runs and shows the reason on failure.
- [OrbitScreen](src/main/java/com/niuqu/atomlibstarter/OrbitScreen.java) opens a new resource scope for each screen, borrows the shared bridge and creates a `RenderHost`, a `PageRenderer` and stable region handles once. It flushes lower batches before preparing and presenting the page. Input uses the displayed layout. Screen removal and client shutdown release owned resources. The platform owns the shared bridge.
- [OrbitArt](src/main/java/com/niuqu/atomlibstarter/OrbitArt.java) separates the sky and controls into two cached regions with immutable text and pause state. Only the satellite and trail in `plan.draw` use the clock. Pausing holds the current position. Include image, font or theme versions in the relevant region input when those assets can change.
- Strict `atomlibRenderCheck` runs before packaging and launch. Run `atomlibRenderGuide -PatomlibGuideLanguage=en` with the same Maven argument for the English integration guide. JFR recording is off by default.

When adapting this starter, update the Java package, `StarterClient.ID`, mod ID and entrypoint in `fabric.mod.json`, language directory, translation keys and project name in `settings.gradle`.
