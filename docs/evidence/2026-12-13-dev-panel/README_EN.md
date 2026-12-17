# 0.11.0 performance panel and starter validation

[简体中文](README.md)

December 13, 2026. Windows x64, RTX 5060 Laptop. Local artifacts are under build/dev-panel/candidate. No changes to AC, FF, player instances or remote repositories. One subagent implemented telemetry followed by the starter. The main agent built the panel and integration guides. Each reviewed the other's work.

## Development panel

[Guide](../../wiki/performance-panel-en.md) · [English view](dashboard-en.png) · [Narrow view](compact.png) · [Measurements](timings.json)

The first orbital window produced 1215 prepare and 1215 draw events. Background and satellite drew every presentation. The sky painted once, controls three times. A reopened window had a separate identity and 340 presentations. The zero-budget example B then drew two regions directly across 176 presentations. The panel keeps page and nested bridge durations separate.

The first window accumulated 295.227 ms in page events. Callback scope covered 79.442 ms. Layout and geometry took 9.475 ms. Remaining preparation, composition and unassigned work accounted for 206.310 ms. Callbacks include library work, driver calls and waits. These numbers do not measure exclusive ownership, GPU time, frame latency or a performance improvement.

Exported using JDK 17 and 21. Edge tests covered 1340 and 375 pixel widths, host and view switching, interval selection, peak navigation and languages. Older legacy and multi-window recordings were replayed. [Tests](panel-test.txt) include empty input, existing output, escaped names, same-name instances, timing arithmetic and failures. Corrected and independently rechecked single-event span, zero-duration peaks and English guide links. The extracted tools generated a byte-identical report.

## Standalone starter

[Instructions](../../../templates/fabric-1.21.1/README_EN.md) · [Build and file hashes](starter.json)

Extracted outside the repository and ran `gradlew.bat --offline -PatomlibRepo=<directory> atomlibRenderCheck build` with JDK 21, Gradle 8.8 and the local Maven input. The strict scan found seven classes and no findings. No nested AtomLib, Skija, Yoga, ASM or native dependencies. Only the English guide command changed in the archive after building.

| Isolated Fabric 1.21.1 single-player run | Playing pixels changed | Paused | Resumed | Reopened |
| --- | ---: | ---: | ---: | ---: |
| [Recording enabled](recorded/run.json) | 5627 | 0 | 6122 | 5587 |
| [Ordinary launch](ordinary/run.json) | 5696 | 0 | 6070 | 5900 |

[Probe](Regression.java) · [Screenshot](recorded/playing2.png) · [Recorded comparison](recorded/motion.json) · [Ordinary comparison](ordinary/motion.json) · [Recording state](ordinary/observed.txt)

Both runs used identical mod artifacts and exercised the actual opening key binding, pause, resume, close and reopen. Motion stayed inside the artwork. Paused screenshots were pixel-identical across the entire 1440 by 900 display. Each game exited normally after opening and closing one shared GL context. The ordinary run had no recording arguments, no active recording at the final check and no JFR file. Disabled instrumentation still checks enablement. We did not measure absolute zero overhead. Click-to-pause and rebinding were not automated. Existing AC resource-path and WoVer tag warnings remained.

## Build and limits

From 19:40 to 19:50 local builds ran `:core:test :runtime:test :ui:test :frontend-checker:test :publishToTestRepository` and `:build :publishToTestRepository :verifyArtifact hiddenGlTest hiddenGlBrokenShaderTest` on eight targets. [Checks](checks.json) include 470 shared tests, 1259 passing hidden GL tests and eight skipped optional microbenchmarks. [Four new tests per target](telemetry.json) cover toggling, failures, continuous changes, fallback and replay. Six examples, three paragraph consumers and one missing-ICU negative test passed. An initial resource task cycle was resolved with explicit guide inclusion. The original Fabric API candidate was unavailable offline. The starter built with 0.116.13+1.21.1 and ran with 0.116.18+1.21.1.

The panel is an offline report. The starter targets Fabric 1.21.1 only. Other operating systems, other loaders in-game, live Vulkan gameplay and long-term VRAM behavior remain unverified. Raw recordings stay in the local build directory.
