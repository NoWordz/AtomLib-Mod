# Development performance panel

The panel reads local JFR recordings outside Minecraft and produces a self-contained HTML file. No server or remote assets are needed. Ordinary gameplay starts no recording, polling, report writer or overlay. The disabled path still checks event enablement.

This is a maintained developer tool. The library includes opt-in events. Installing AtomLib alone adds no key or screen. Only the optional `atomlibstarter` mod binds O to its animation demo. You can profile your own host without installing any starter.

## Capture and inspect

1. Use an AtomLib 0.11.0 candidate with page diagnostics. Keep `RenderPanel.java`, `panel.html` and `atomlib.jfc` together. Add the following JVM argument to a development instance only. Use absolute paths without commas and choose a writable recording location.
2. Exercise a cold open, steady state, continuous motion, pause, input changes, resize and reopen. Exit normally to flush the recording. Remove the option before regular play.
3. Run the command with JDK 17 or later and a fresh destination path. Drop the `tools/render/` prefix when running from the extracted tools directory.

~~~text
-XX:StartFlightRecording=settings=/path/to/atomlib.jfc,filename=/path/to/screen.jfr,dumponexit=true
~~~

~~~sh
java tools/render/RenderPanel.java /path/to/screen.jfr screen-en.html en
~~~

The report includes selected events and may expose host names, stack hints, layer labels and the recording filename. Review before sharing. Raw JFR data may reveal additional local information. An empty recording produces a diagnostic instead of invented results.

## Interpreting the data

Select a host in the upper right. In-process identifiers help separate same-name windows. Drag across the chart to select an interval. Click to inspect a bin, use the arrow keys to step or find the peak to narrow the statistics. Filtering uses event start time relative to the first host event. Large spikes trigger a logarithmic vertical scale.

| View | What it measures | Limits |
| --- | --- | --- |
| Page | Plan building, dynamic callbacks, local painters, layout and presentation geometry | Callbacks may invoke library code and wait for drivers. Layout can invoke host measurements |
| Bridge | State handling, target rebuilds, painting and submission | Painting can include nested work. Submission time is not GPU execution time |
| Layers | Reuse, redraw, allocation, release, eviction and unavailability | Interval allocation and release totals do not measure live VRAM |
| Vulkan | Submission outcomes, handoffs and unresolved ownership | Untagged device batches cannot be attributed to a host |

**Do not add page and bridge durations.** They can nest. Page percentiles count preparation and presentation as separate events. The details table separates the two operations. Older recordings retain their original unassigned time when detailed fields are missing. Older captures without page events can still show bridge timing. A legacy stack hint is not a verified host identity. Measure game frame times and work outside the bridge separately.

## Page timing boundaries

Each row partitions a page event. Use the peak control to inspect spikes, then select a steady interval separately.

- **Host callback scope** includes plan construction, dynamic drawing and local painters. **Layout and geometry** covers layout and presentation coordinates.
- **Cache preparation** includes budgeting, eviction, comparisons and resource preparation. Redraw and local painters are excluded. Hits still require validation.
- **Layer redraw and submit** measures the bridge or device call for updated content, excluding local painters. In Bridge details, inspect capture, normalization, reset, restore, rebuild and submission by layer. Main target submission occurs outside page presentation.
- **Texture borrowing** covers the OpenGL borrow and registration for deferred release. **Composition and fallback** includes checks, drawing, replay, direct drawing safeguards and cleanup, excluding borrowing and local painters.
- **Unassigned** retains plan allocation, clipping and restoration, transforms around dynamic callbacks, iteration, exception cleanup and timing boundaries. All measurements are elapsed time on the calling thread. Scheduling and driver waits may be included. GPU busy time requires separate measurement.

## Continuous motion

- Stable layer hits can coexist with a callback running every presentation. A paused animation may still draw an unchanged pose.
- If every frame changes the input, check for a clock or animation value in a whole-page cache key. Move dynamic content to `plan.draw` and leave stable ink in `plan.region`. Draw directly when content never repeats.
- Inspect cold allocation, reload, size and sample changes, eviction and budget pressure separately. Check pixels with and without a budget before comparing the same interaction. Page details distinguish replay and direct drawing.
- Inspect both cold and steady intervals. Recording, stack capture and system load can all affect results.

[Page pipeline](page-pipeline-en.md) · [Integration checks](render-check-en.md) · [Starter](../../templates/README_EN.md)
