# Cross-frame image reuse in a single-page host

[简体中文](README.md) · [Reviewed data](audit.json) · [Build checks](builds.json)

On 17 December 2026 at 19:31–19:35 China time the reviewer ran four isolated Fabric 1.21.1 clients on Windows x64 with JDK 21, RTX 5060 Laptop and JFR enabled. B is the delivered JAR. A replaces only BorrowedFrame, GlLayerStorage and GpuLayer with pre-change classes, keeping identical host GL natives and adjacent image reuse. All runs used the same unmodified Orbit host. Timing is elapsed milliseconds on the calling thread. Opening runs from dispatch of O through the first observed Orbit frame end. Page time sums preparation and drawing per frame. Borrowing is nested. Each run has 300 animation intervals and 299 paused intervals, excluding the first and transition frames. Percentiles use nearest rank.

|Run|Open|First page|Moving P50|Moving P95|Page P50|Borrow P50|Paused P50|Paused P95|
|---|---:|---:|---:|---:|---:|---:|---:|---:|
|B8|197.2639|64.5128|1.8431|2.8653|0.0934|0.0021|1.7722|2.3399|
|A8|167.0604|52.3523|1.8172|2.8151|0.0997|0.0161|1.6685|2.2211|
|A9|189.9787|56.095|1.7818|2.7957|0.1036|0.0162|1.6685|2.1426|
|B9|211.5999|73.0567|1.855|2.6716|0.0877|0.002|1.6855|2.243|

The original A6–B7 probe only sent a key release. Its second segment was still animated. Disregard the original pause labels in results.json. The corrected probe dispatches both press and release and verifies one control repaint at transition via JFR. Use python build/reuse17/measure.py B8 A8 A9 B9 to recompute. The game used OpenGL 3.2 and did not exercise the 4.2 allocation path. The game logged an existing WorldWeaver tag error. These measurements do not establish GPU completion time or gains for legacy hosts.

## Candidate checks

19:24–19:30 China time. All 470 tests across core, ui, runtime and frontend-checker passed. With ATOMLIB_SKIJA_HOST_GL pointing to build/v011-main/native, python build/reuse17/build.py eight ran :build, :publishToTestRepository (local only), :verifyArtifact, hiddenGlTest and hiddenGlBrokenShaderTest offline. Across eight targets 1,291 tests passed and one optional context creation benchmark per target was skipped. Each target checked view identity and pixel equality over 100 frames and closure on update. The eight packages are in build/reuse17/players. The [standalone check](single.json) used the Fabric 1.21.1 package without the starter. All 34 bindings matched the no-library control byte for byte. O opened no screen for two seconds and JFR remained off. Independent review completed.

## Recording disabled

At 19:35–19:37 China time, four fresh runs in A10, B10, B11, A11 order used identical probe bytecode, host, scene and settings. Each variant pooled 600 moving and 598 paused intervals. Nearest-rank results in milliseconds. [Runs](ordinary.json) · [Probe](Run.java) · [Analysis](ordinary.py)

|Scene|A median|B median|A P95|B P95|A P99|B P99|
|---|---:|---:|---:|---:|---:|---:|
|Moving|1.8917|1.7157|2.7121|2.6612|3.2265|3.4884|
|Paused|1.7435|1.6425|2.4852|2.1398|3.0549|2.5515|

Moving median fell 9.3% overall, 15.3% and 2.1% by pair. P99 rose 8.1%. Paused median fell 5.8%. Opening took 168.0 and 176.8 for A, 179.9 and 166.0 for B. With JFR enabled, moving page median fell from 0.1023 to 0.0891 and borrowing from 0.0161 to 0.0020, while frame interval rose from 1.7987 to 1.8488. Two independent launches per condition cannot establish full-frame causality. The benefit applies to hosts already using resident layers.

At 19:38 an OpenGL 4.2 hidden window verified immutable storage, identical pixels over 100 frames and failure cleanup. Alternating 400 samples per path from allocation to first clear and completion at 728×324 took 0.4635 versus 0.4678 median and 0.6405 versus 0.6788 P95. No first-allocation speedup established. [Samples](storage.csv) · [Test](StorageTest.java). Long-term VRAM, device loss and seven other game targets were not exercised in game. No release.
