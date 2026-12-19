// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.AtomLibRuntime;
import com.atom.lib.geometry.Viewport;
import com.atom.lib.layout.LayoutNode;
import com.atom.lib.layout.LayoutStyle;
import com.atom.lib.layout.LayoutTree;
import com.atom.lib.layout.Length;
import com.atom.lib.layout.NodeId;
import io.github.humbleui.skija.Paint;
import java.io.IOException;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class PagePhaseTest extends HiddenGlFixture {
    private static final String EVENT = "com.atomlib.PagePhase";
    private static final NodeId LEFT = new NodeId("left"), RIGHT = new NodeId("right");
    private static final Viewport VIEW = new Viewport(24, 12, 1);
    private static final long TILE = 12 * 12 * 4;
    private static final LayoutStyle CELL = LayoutStyle.column().size(Length.points(12),Length.points(12));
    private static final LayoutTree TREE = new LayoutTree(new LayoutNode(new NodeId("page"),
            LayoutStyle.row(), List.of(LayoutNode.leaf(LEFT.value(), CELL, null, 0),
            LayoutNode.leaf(RIGHT.value(), CELL, null, 0)), null, 0));
    @TempDir Path directory;

    private List<RecordedEvent> finish(Recording recording) throws IOException {
        recording.stop();
        Path file = directory.resolve("page.jfr");
        recording.dump(file);
        return RecordingFile.readAllEvents(file).stream()
                .filter(e -> EVENT.equals(e.getEventType().getName()))
                .sorted(Comparator.comparing(RecordedEvent::getStartTime)).toList();
    }

    private static void phase(RecordedEvent e, String phase, boolean success, int dynamic, int regions,
                              int cached, int replay, int direct) {
        assertEquals(phase, e.getString("phase"));
        assertEquals(success, e.getBoolean("success"));
        assertEquals(dynamic, e.getInt("dynamicCalls"));
        assertEquals(regions, e.getInt("regionCalls"));
        assertEquals(cached, e.getInt("cacheDraws"));
        assertEquals(replay, e.getInt("replays"));
        assertEquals(direct, e.getInt("directDraws"));
        long layout = e.getDuration("layoutNanos").toNanos();
        long build = e.getDuration("buildNanos").toNanos();
        long painting = e.getDuration("dynamicNanos").toNanos();
        long local = e.getDuration("regionNanos").toNanos();
        long cache = e.getDuration("cacheNanos").toNanos();
        long raster = e.getDuration("rasterNanos").toNanos();
        long borrow = e.getDuration("borrowNanos").toNanos();
        long composite = e.getDuration("compositeNanos").toNanos();
        assertTrue(cache >= 0 && raster >= 0 && borrow >= 0 && composite >= 0);
        if (phase.equals("draw")) {
            assertEquals(0, cache);
            assertEquals(0, raster);
            if (cached == 0) assertEquals(0, borrow);
            else assertTrue(borrow > 0);
            if (cached + direct + replay > 0) assertTrue(composite > 0);
            else assertEquals(0, composite);
            assertEquals(0, layout);
            assertEquals(0, build);
        } else {
            assertEquals(0, borrow);
            assertEquals(0, composite);
            if (regions > 0) assertTrue(raster > 0);
            else assertEquals(0, raster);
        }
        if (dynamic == 0) assertEquals(0, painting);
        if (regions == 0) assertEquals(0, local);
        assertFalse(e.getDuration().isNegative());
        assertTrue(e.getDuration("elapsedNanos").toNanos() >= layout + build + painting + local + cache + raster + borrow + composite, "Overlapping phase timings");
    }

    @Test void animatedOverlayAndChangingTileDoNotChargeTheStablePainterAgain() throws Exception {
        var target = framebuffer(24,12);
        int[] calls = new int[3];
        try (var recording = new Recording(); var rt = AtomLibRuntime.open("animation");
             var bridge = new SkijaRenderBridge(rt);
             var host = bridge.openHost("trail", 2*TILE, () -> RenderCapabilities.DIRECT_GL, () -> target);
             var page = host.createPageRenderer("route")) {
            var stable = page.<Integer>region(LEFT, (c,r,color) -> { calls[0]++; c.clear(color); });
            var changing = page.<Integer>region(RIGHT, (c,r,color) -> { calls[1]++; c.clear(color); });
            recording.enable(EVENT);
            recording.enable("com.atomlib.GlBridgePass");
            recording.start();
            for (int i = 0; i < 12; i++) {
                int frame = i;
                page.prepare(TREE, VIEW, plan -> {
                    plan.draw((c,f) -> c.clear(0));
                    plan.region(stable, 0xff112233);
                    plan.region(changing, 0xff000000 | frame);
                    plan.draw((c,f) -> {
                        calls[2]++;
                        try (var p = new Paint().setColor(0xffff0000)) { c.drawCircle(frame+.5f, 4, 2, p); }
                    });
                });
                page.drawMain();
            }
            var events = finish(recording);
            assertEquals(24, events.size());
            assertTrue(events.get(0).getLong("cacheNanos") > 0);
            assertArrayEquals(new int[]{1,12,12}, calls);
            assertArrayEquals(new int[]{255,0,0,255},pixel(target,11,7));
            assertArrayEquals(new int[]{0,0,11,255},pixel(target,20,7));
            for (int i = 0; i < 12; i++) {
                phase(events.get(2*i), "prepare", true, 0, i == 0 ? 2 : 1, 0, 0, 0);
                phase(events.get(2*i+1), "draw", true, 2, 0, 2, 0, 0);
            }
            assertTrue(events.get(0).getLong("layoutNanos") > 0);
            assertTrue(events.get(0).getLong("buildNanos") > 0);
            assertTrue(events.get(0).getLong("regionNanos") > 0);
            assertTrue(events.get(1).getLong("dynamicNanos") > 0);
            for (var e : events) {
                assertEquals("trail", e.getString("host"));
                assertEquals(System.identityHashCode(host), e.getInt("hostIdentity"));
                assertEquals("route", e.getString("page"));
                assertEquals(System.identityHashCode(page), e.getInt("pageIdentity"));
            }
        }
    }

    @Test void cacheHitDoesNotChargeRasterAndDirectFailureKeepsNestedTimeSeparate() throws Exception {
        var target = framebuffer(24,12);
        try (var recording = new Recording(); var rt = AtomLibRuntime.open("cache-hit");
             var bridge = new SkijaRenderBridge(rt);
             var host = bridge.openHost("tiles", TILE, () -> RenderCapabilities.DIRECT_GL, () -> target);
             var page = host.createPageRenderer("tiles")) {
            var stable = page.<Integer>region(LEFT, (c,r,s) -> c.clear(s));
            var fail = page.<Integer>region(RIGHT, (c,r,s) -> { throw new IllegalArgumentException("direct"); });
            recording.enable(EVENT);
            recording.start();
            for (int i = 0; i < 2; i++) {
                page.prepare(TREE, VIEW, p -> { p.region(stable, 0xff123456); p.region(fail, 1); });
                assertThrows(IllegalArgumentException.class, page::drawMain);
            }
            var events = finish(recording);
            assertEquals(4, events.size());
            phase(events.get(0), "prepare", true, 0, 1, 0, 0, 0);
            phase(events.get(1), "draw", false, 0, 1, 1, 0, 0);
            phase(events.get(2), "prepare", true, 0, 0, 0, 0, 0);
            assertTrue(events.get(2).getLong("cacheNanos") > 0);
            phase(events.get(3), "draw", false, 0, 1, 1, 0, 0);
        }
    }

    @Test void actualPathAfterEvictionAndBudgetFallbackIsCountedOnEachDraw() throws Exception {
        var target = framebuffer(24,12);
        int[] calls = new int[2];
        try (var recording = new Recording(); var rt = AtomLibRuntime.open("fallback");
             var bridge = new SkijaRenderBridge(rt);
             var host = bridge.openHost("tiles", TILE, () -> RenderCapabilities.DIRECT_GL, () -> target);
             var page = host.createPageRenderer("map"); var other = host.createLayer("other",12,12)) {
            var a = page.<Integer>region(LEFT, (c,r,color) -> { calls[0]++; c.clear(color); });
            var b = page.<Integer>region(RIGHT, (c,r,color) -> { calls[1]++; c.clear(color); });
            recording.enable(EVENT);
            recording.start();
            page.prepare(TREE, VIEW, p -> { p.region(a, 0xffff0000); p.region(b, 0xff00ff00); });
            assertEquals(LayerUpdate.Status.REDRAWN, other.update(1,c -> c.clear(0)).status());
            page.drawMain();
            assertArrayEquals(new int[]{1,1},calls);
            page.drawMain();
            assertArrayEquals(new int[]{2,2},calls);
            var events = finish(recording);
            assertEquals(3, events.size());
            phase(events.get(0), "prepare", true, 0, 1, 0, 0, 0);
            phase(events.get(1), "draw", true, 0, 1, 0, 1, 1);
            phase(events.get(2), "draw", true, 0, 2, 0, 0, 2);
            assertTrue(events.get(1).getLong("regionNanos") > 0);
        }
    }

    @Test void enablingAndDisablingMidPlanDoesNotRetainAnEventOrMixSameNameHosts() throws Exception {
        var target = framebuffer(24,12);
        try (var recording = new Recording(); var rt = AtomLibRuntime.open("switch");
             var bridge = new SkijaRenderBridge(rt);
             var a = bridge.openHost("same", TILE, () -> RenderCapabilities.DIRECT_GL, () -> target);
             var b = bridge.openHost("same", 0, () -> RenderCapabilities.DIRECT_GL, () -> target);
             var first = a.createPageRenderer("same"); var second = b.createPageRenderer("same")) {
            var red = first.<Integer>region(LEFT, (c,r,color) -> c.clear(color));
            var green = second.<Integer>region(LEFT, (c,r,color) -> c.clear(color));
            recording.start();
            first.prepare(TREE, VIEW, p -> { p.region(red, 0xffff0000); p.draw((c,f) -> c.drawColor(0)); });
            first.drawMain();
            recording.enable(EVENT);
            first.drawMain();
            second.prepare(TREE, VIEW, p -> p.region(green, 0xff00ff00));
            second.drawMain();
            recording.disable(EVENT);
            second.drawMain();
            recording.enable(EVENT);
            second.drawMain();
            var events = finish(recording);
            assertEquals(4, events.size());
            phase(events.get(0), "draw", true, 1, 0, 1, 0, 0);
            phase(events.get(1), "prepare", true, 0, 0, 0, 0, 0);
            phase(events.get(2), "draw", true, 0, 1, 0, 0, 1);
            phase(events.get(3), "draw", true, 0, 1, 0, 0, 1);
            for (int i=0; i<events.size(); i++) {
                var e = events.get(i);
                assertEquals(System.identityHashCode(i==0 ? a : b), e.getInt("hostIdentity"));
                assertEquals(System.identityHashCode(i==0 ? first : second), e.getInt("pageIdentity"));
            }
        }
    }

    @Test void failedCallbacksAreMeasuredOnceAndSubsequentPassesRecover() throws Exception {
        var target = framebuffer(24,12);
        var error = new IllegalArgumentException("callback failed");
        try (var recording = new Recording(); var rt = AtomLibRuntime.open("exceptions");
             var bridge = new SkijaRenderBridge(rt);
             var host = bridge.openHost("faults", TILE, () -> RenderCapabilities.DIRECT_GL, () -> target);
             var page = host.createPageRenderer("panel")) {
            var fail = page.<Integer>region(LEFT, (c,r,s) -> { throw error; });
            recording.enable(EVENT);
            recording.start();
            assertSame(error, assertThrows(IllegalArgumentException.class,
                    () -> page.prepare(TREE,VIEW,p -> { p.draw((c,f) -> fail()); throw error; })));
            assertSame(error, assertThrows(IllegalArgumentException.class,
                    () -> page.prepare(TREE,VIEW,p -> p.region(fail,1))));
            page.prepare(TREE,VIEW,p -> p.draw((c,f) -> { c.clear(0); throw error; }));
            assertSame(error, assertThrows(IllegalArgumentException.class,page::drawMain));
            page.prepare(TREE,VIEW,p -> p.draw((c,f) -> c.clear(0xff112233)));
            page.drawMain();
            var events = finish(recording);
            assertEquals(6, events.size());
            phase(events.get(0), "prepare", false, 0, 0, 0, 0, 0);
            assertTrue(events.get(0).getLong("buildNanos") > 0);
            phase(events.get(1), "prepare", false, 0, 1, 0, 0, 0);
            phase(events.get(2), "prepare", true, 0, 0, 0, 0, 0);
            phase(events.get(3), "draw", false, 1, 0, 0, 0, 0);
            assertTrue(events.get(3).getLong("dynamicNanos") > 0);
            phase(events.get(4), "prepare", true, 0, 0, 0, 0, 0);
            phase(events.get(5), "draw", true, 1, 0, 0, 0, 0);
            assertArrayEquals(new int[]{17,34,51,255},pixel(target,0,0));
        }
    }

    @Test void batchHasOneGuardAndSubmitWithIdenticalPixelsAndRejectsForeignPages() throws Exception {
        var main = framebuffer(24,12);
        try (var recording = new Recording(); var rt = AtomLibRuntime.open("batch");
             var bridge = new SkijaRenderBridge(rt);
             var host = bridge.openHost("same", TILE, () -> RenderCapabilities.DIRECT_GL, () -> main);
             var other = bridge.openHost("same", 0, () -> RenderCapabilities.DIRECT_GL, () -> main);
             var a = host.createPageRenderer("a"); var b = host.createPageRenderer("b");
             var foreign = other.createPageRenderer("x")) {
            var order = new StringBuilder();
            var pages = new PageRenderer[]{a,b};
            a.prepare(TREE, VIEW, p -> p.draw((c,f) -> {
                order.append('a');
                pages[1] = foreign;
                c.clear(0xff112233);
            }));
            foreign.prepare(TREE, VIEW, p -> p.draw((c,f) -> fail()));
            assertThrows(IllegalArgumentException.class, () -> host.drawPages(a,foreign));
            assertThrows(IllegalStateException.class, () -> host.drawPages(a,b));
            assertEquals(0,order.length());
            var tile = b.<Integer>region(LEFT,(c,r,v) -> c.clear(v));
            b.prepare(TREE, VIEW, p -> {
                p.region(tile,0x80ff0000);
                p.draw((c,f) -> order.append('b'));
            });
            recording.enable("com.atomlib.GlBridgePass");
            recording.start();
            a.drawMain();
            b.drawMain();
            var reference = GpuLayerReuseTest.rgba(main);
            pages[1] = b;
            host.drawPages(pages);
            assertArrayEquals(reference,GpuLayerReuseTest.rgba(main));
            assertEquals("abab",order.toString());
            recording.stop();
            var file = directory.resolve("batch.jfr");
            recording.dump(file);
            var passes = RecordingFile.readAllEvents(file).stream()
                    .filter(e -> e.getEventType().getName().equals("com.atomlib.GlBridgePass")).toList();
            assertEquals(3,passes.size());
            var sorted = passes.stream().sorted(Comparator.comparing(RecordedEvent::getStartTime)).toList();
            assertFalse(sorted.get(0).getBoolean("pendingImageReads"));
            assertTrue(sorted.get(1).getBoolean("pendingImageReads"));
            assertTrue(sorted.get(2).getBoolean("pendingImageReads"));
            assertEquals(sorted.get(0).getInt("captureNativeCalls"), sorted.get(2).getInt("captureNativeCalls"));
            assertEquals(sorted.get(1).getInt("restoreNativeCalls"), sorted.get(2).getInt("restoreNativeCalls"));
            for (var pass : passes) {
                assertEquals("main",pass.getString("path"));
                assertTrue(pass.getBoolean("success"));
                assertEquals(1,pass.getInt("submissions"));
                assertTrue(pass.getInt("captureNativeCalls") > 0);
            }
            b.prepare(TREE,VIEW,p -> p.draw((c,f) -> {throw new IllegalArgumentException("paint");}));
            assertThrows(IllegalArgumentException.class, () -> host.drawPages(a,b,a));
            assertEquals("ababa",order.toString());
            host.drawPages(a);
            assertEquals("ababaa",order.toString());
        }
    }
}
