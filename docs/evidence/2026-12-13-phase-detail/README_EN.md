# Page timing and standalone starters

[简体中文](README.md) · [Development panel](../../wiki/performance-panel-en.md) · [Starters](../../../templates/README_EN.md)

Local 0.11.0 candidate on main, Windows x64, December 13, 2026. The eight library JARs are in `build/phase-detail/candidate/players`. A separate `developers` directory contains the build input, tools, reports and starter archives. Nothing was published.

## What the original 69.9% included

The first window in the [original sample](../2026-12-13-dev-panel/timings.json) had 1,215 pairs of events. Page time totaled 295.2265 ms. Host callback scope consumed 79.4422 ms and layout took 9.4747 ms. Of the remaining 206.3096 ms, 117.9553 ms was in preparation and 88.3543 ms in presentation. The first preparation alone contributed 82.8681 ms to the remainder. Its sky submission accounted for 66.4512 ms. All four layer submits totaled 67.4730 ms. Finer details were unavailable. See the [recalculation](previous.json).

## Two accounting methods on the same new recording

The [new sample](settled.json) includes opening, pausing, resuming and closing. Its first window had 1,888 pairs totaling 537.7569 ms. Callback scope took 184.3454 ms and layout took 25.3727 ms, leaving 328.0388 ms or 61.0% under the original definition.

| Scope | Total ms | Share of page time |
| --- | ---: | ---: |
| Cache preparation | 82.3446 | 15.3% |
| Layer redraw and submission | 22.1867 | 4.1% |
| OpenGL texture borrowing | 89.3444 | 16.6% |
| Composition and fallback | 82.7003 | 15.4% |
| Still unassigned | 51.4628 | 9.6% |

These are elapsed times on the calling thread, including possible scheduling and driver waits. They cannot establish GPU time, frame rate or exclusive responsibility. Host code can call the library and layout can invoke host measurements. Redraw excludes local callbacks. Composition excludes borrowing and local fallback callbacks. The residual spans preparation (4.8309 ms) and presentation (46.6319 ms), including plan creation, iteration, clipping and transforms around callbacks. Both definitions use the same events, so increased coverage implies no speedup. Reopening added a separate 1,380 presentations. The zero-budget host recorded 243 presentations, 486 direct draws, zero borrowing and zero layer redraw time. See [per-instance results](timings.json).

## Priorities

1. Use fixed frame sequences to separate cold entry from subsequent frames. Compare pass counts, state capture and submission. Main target capture accounted for 447.8160 of 805.9579 ms in the old recording and 114.4249 of 950.3661 ms in the new one. Both recorded 274 capture calls, 202 restore calls and 32 texture units per pass. Page and bridge totals overlap. Test batching consecutive calls within one host and target without crossing vanilla draws. Preserve host isolation. See [old counters](old-state.txt) and [new counters](new-state.txt).
2. Compare per-draw texture borrowing with reuse constrained by resource lifetime. Cover many layers, continuous motion and partial invalidation. Verify submission failures, reload, eviction, delayed release and identical pixels while staying on the GPU. No texture lifetime changes were made here.
3. Measure first layer submission independently before considering page-specific warmup. Hosts should first check duplicate drawing and overly broad invalidation. Existing AC and FF use legacy entry points. This sample cannot establish their exclusive costs.

## Verification limits

- 20:12–20:24 local time. Root tasks `:core:test :ui:test :runtime:test :frontend-checker:test :publishToTestRepository` and per-target `:build :publishToTestRepository :verifyArtifact hiddenGlTest hiddenGlBrokenShaderTest`. 470 root tests and 1,267 hidden GL tests passed. Eight optional microbenchmarks skipped. All ten consumer checks passed including expected rejection of missing ICU. See [checks](checks.json) and [artifact boundaries](boundary.json).
- 20:17–20:18. With and without AtomLib, Fabric 1.21.1 used the same [observer](Run.java). The [library](atomlib-keys.txt) and [control](control-keys.txt) sets of 34 key bindings matched byte for byte. Dispatching O opened no screen over two seconds and no recording was active. The isolated seed initially required WoVer, so the test copy used vanilla dimensions. The initial observer assumed at least 50 bindings. The actual constructor creates 25 plus 9, now compared exactly. All eight JARs and nested dependencies were inspected for starter, panel and key registration symbols.
- 20:20–20:28. Isolated Fabric 1.21.1 with existing AC, FF, examples and the starter. The [first](dashboard.json) and [second](quiet.json) attempts failed the animation bounds check due to the vanilla save indicator. The first preparation reached 561.1087 ms during concurrent builds. Both are retained for variability only. The final [driver](Regression.java) waited for the indicator to fade on open and reopen. Full-screen checks passed with recording [on](recorded/motion.json) and [off](ordinary/motion.json). Paused images matched exactly. Motion stayed inside the sky region. Both runs exited successfully with existing AC font license path and WoVer tag errors. No controlled performance comparison was attempted.
- JDK 17 and 21 export, Edge verification of both locales, old recordings, detail values, selection and compact width. [Dashboard](dashboard-en.png) · [compact view](compact.png) · [checks](views.txt). The original JFR lives at `build/dev-panel/game-on/report/render.jfr` and the new sample at `build/phase-detail/settled-on/report/render.jfr`. See [analysis](analyze.py). Raw recordings are excluded from the distribution.
- Run `python templates/starter.py --out build/starter-eight/verify --repo build/phase-detail/maven --jobs 2` for [starter checks](templates.json). These verify builds, strict integration checks, packaging boundaries and client tasks. Fabric 1.21.1 was also built outside the repository and exercised in game. Seven additional in-game targets, physical Vulkan devices, other operating systems, long-term VRAM and remote CI were outside this verification.
