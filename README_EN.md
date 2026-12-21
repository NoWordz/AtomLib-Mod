[简体中文](README.md) · **English**

<p align="center"><img src="assets/branding/logo-original.png" width="120" alt="AtomLib logo"></p>

<h1 align="center">AtomLib</h1>

<p align="center"><em>A client-side library for drawing, arranging, and animating Minecraft mod interfaces.</em></p>

<p align="center">
  <a href="https://github.com/NoWordz/AtomLib-Mod/releases/latest"><strong>Download</strong></a> ·
  <a href="https://github.com/NoWordz/AtomLib-Mod/wiki/getting-started">Getting started</a> ·
  <a href="https://github.com/NoWordz/AtomLib-Mod/wiki/English">Documentation</a> ·
  <a href="CHANGELOG.md">Changelog</a>
</p>

**Planning a 0.11.0 integration?** Share the platform bridge even for offscreen drawing. Choose the optional page renderer for layout and regional caching or keep your own UI framework. [Integration choices](docs/wiki/choosing-atomlib-en.md) · [Page pipeline](docs/wiki/page-pipeline-en.md) · [Build checks](docs/wiki/render-check-en.md)

[Development performance panel](docs/wiki/performance-panel-en.md) · [Standalone starter](templates/README_EN.md)

AtomLib alone adds no screen or key binding. All eight targets have an optional starter mod. Only that mod binds O to its animation demo. The external performance panel reads recordings made explicitly by developers.

## What it is

AtomLib is a UI library for Minecraft client mod developers. Host mods own their screens, state, and lifecycle.

## Features

- **Layout and rendering** with Yoga layout, Skija drawing and Minecraft adapters for backdrop blur and vanilla item icons.
- **Window-local sessions** with independent themes, motion and feedback.
- **Controls and collections** for dialogs, text and numeric editing, and virtual grids and tables.
- **Collection skins** can supply their own item surfaces, table headers and scrollbars while retaining the default appearance for existing hosts.
- **Host integration** uses one shared bridge. The 0.11.0 candidate includes [build checks and profiling](docs/wiki/render-check-en.md).
- **Frontend contracts** that check approved UI design, interactions and feedback using Gradle.

## Compatibility

| Minecraft | Loader | Java | Install on | Required dependencies |
| --- | --- | --- | --- | --- |
| 26.3 | Fabric Loader 0.19.3+ | 25 | Client | — |
| 26.2 | Fabric Loader 0.18.4+ | 25 | Client | — |
| 26.1.2 | Fabric Loader 0.18.4+ | 25 | Client | — |
| 1.21.11 | Fabric Loader 0.17.3+ | 21 | Client | — |
| 1.21.1 | Fabric Loader 0.16.9+ | 21 | Client | — |
| 1.21.1 | NeoForge 21.1+ | 21 | Client | — |
| 1.20.1 | Fabric Loader 0.16.9+ | 17 | Client | — |
| 1.20.1 | Forge 47+ | 17 | Client | — |

The table lists loader requirements for main-branch builds. Existing release JARs retain their declared requirements. AtomLib itself needs no Fabric API. Host mods may have their own requirements.

Download the JAR for your Minecraft version and loader and put it in the instance's `mods/` folder alongside the host mod. For the Maven archive and offline native ZIPs, see [Getting started](https://github.com/NoWordz/AtomLib-Mod/wiki/getting-started).

### Client natives

| Client OS | JVM architectures | Native libraries |
| --- | --- | --- |
| Windows | x64, ARM64 | Bundled in the JAR |
| macOS, glibc Linux | x64, ARM64 | Downloaded in the background and cached for offline use |
| Android | x64, ARM64 | From 0.8.2, Skija downloads in the background and Yoga ships in the installation JAR |

This branch uses upstream Skija and tries Aliyun, Maven Central, then HumbleUI GitHub. On macOS and Linux, Yoga uses Aliyun first and Maven Central second. Windows ships its native libraries in the installation JAR. If extraction fails, import an intact installation JAR of the same version. If preparation fails, open **AtomLib native libraries** from the Minecraft title screen to retry. On macOS and Linux, import the matching offline ZIP from the release. On Android, import the matching `skija-android-*-0.143.18.jar` saved on the device. Dedicated servers skip native preparation.

## Development

Your mod owns its screens, state and lifecycle. Use the local Maven archive from the release and wait for native preparation before creating a Skija or Yoga UI. [Client native integration](docs/wiki/getting-started.md#client-natives)

[Integration examples](examples/) · [Build from source](docs/releasing.md) · [Project status](docs/STATUS.md)

## Third-party components and acknowledgements

| Project or contributor | Use or contribution |
| --- | --- |
| [ar_zhe / Module Shop](https://github.com/Ar-Zhe/Module-Shop) | Grid, table, and input design references |
| [Muonium Player](https://github.com/zihe114514/MuoniumPlayer-multiversion) | Rendering reference and Android GL redirector source |
| [AtomChat](https://github.com/NoWordz/AtomChat-Mod) | UI primitives, themes, and interaction design |
| [Skija](https://github.com/HumbleUI/Skija), [HumbleUI Types](https://github.com/HumbleUI/Types) | Drawing and geometry types |
| [Yoga](https://www.yogalayout.dev/), [LWJGL](https://www.lwjgl.org/) | Layout engine and native bindings |
| [ICU4J](https://github.com/unicode-org/icu) | Unicode segmentation for optional paragraph layout |
| [Lucide](https://lucide.dev/), [Feather](https://feathericons.com/) | Control icons |
| [DuffyBro](https://freesound.org/people/DuffyBro/sounds/319107/) | Source audio for feedback sounds |
| [Noto Sans CJK SC](https://github.com/notofonts/noto-cjk) | Bundled subset fonts |

## License

AtomLib code is [Apache-2.0](LICENSE). AtomChat adaptations retain the MIT license. Third-party notices are listed in [NOTICE](NOTICE) and [licenses](licenses/).

Copyright © 2026 E33EPUS and NoWordz.
