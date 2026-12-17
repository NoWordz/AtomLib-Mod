// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.AtomLibRuntime;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.types.Rect;
import java.util.concurrent.CompletableFuture;
import org.junit.jupiter.api.Test;
import static com.atom.lib.client.render.LayerUpdate.Status.*;
import static com.atom.lib.client.render.PaintCache.Path.*;
import static org.junit.jupiter.api.Assertions.*;

class PaintCacheTest extends HiddenGlFixture {
    private record Ink(String text) {
        int color() { return text.equals("Aa") ? 0xffff0000 : 0xff00ff00; }
    }

    private static final Ink RED = new Ink("Aa"), GREEN = new Ink("BB");

    private static class Swatch {
        int calls;
        void paint(Canvas c, Ink ink) {
            calls++;
            c.clear(0);
            try (var p = new Paint().setColor(ink.color())) {
                c.drawRect(Rect.makeXYWH(-1, -1, 5, 5), p);
            }
        }
    }

    @Test void optInOnlyAndEqualHashCodesNeverReuseDifferentValues() {
        var main = framebuffer(24, 16);
        var paint = new Swatch();
        assertEquals(RED.hashCode(), GREEN.hashCode());
        try (var runtime = AtomLibRuntime.open("equality"); var bridge = new SkijaRenderBridge(runtime);
             var host = bridge.openHost("explicit", 256, () -> RenderCapabilities.DIRECT_GL, () -> main);
             var cache = host.createPaintCache("foreground", 8, 8, paint::paint)) {
            host.drawMain((c, frame) -> {
                assertEquals(DIRECT, cache.drawInto(frame, RED, 0, 0));
                assertEquals(DIRECT, cache.drawInto(frame, RED, 8, 0));
            });
            assertEquals(2, paint.calls);
            assertEquals(REDRAWN, cache.prepare(RED).status());
            assertEquals(REUSED, cache.prepare(new Ink("Aa")).status());
            host.drawMain((c, frame) -> {
                assertEquals(LAYER, cache.drawInto(frame, new Ink("Aa"), 0, 0));
                assertEquals(DIRECT, cache.drawInto(frame, GREEN, 8, 0));
                assertEquals(LAYER, cache.drawInto(frame, RED, 16, 0));
            });
            assertEquals(4, paint.calls);
            assertTrue(host.pendingPaints.isEmpty());
            assertArrayEquals(new int[]{255,0,0,255}, pixel(main, 1, 14));
            assertArrayEquals(new int[]{0,255,0,255}, pixel(main, 9, 14));
            assertEquals(REDRAWN, cache.prepare(GREEN).status());
            host.drawMain((c, frame) -> assertEquals(LAYER, cache.drawInto(frame, GREEN, 0, 0)));
            assertEquals(5, paint.calls);
            assertArrayEquals(new int[]{0,255,0,255}, pixel(main, 1, 14));
        }
    }

    @Test void evictionBeforePresentationReplaysWithoutInvokingThePainterTwice() {
        var main = framebuffer(24, 16);
        var paint = new Swatch();
        try (var runtime = AtomLibRuntime.open("eviction"); var bridge = new SkijaRenderBridge(runtime);
             var host = bridge.openHost("one", 256, () -> RenderCapabilities.DIRECT_GL, () -> main);
             var cache = host.createPaintCache("foreground", 8, 8, paint::paint);
             var competitor = host.createLayer("other", 8, 8)) {
            assertEquals(REDRAWN, cache.prepare(RED).status());
            assertEquals(REDRAWN, competitor.update(3, c -> c.clear(0xff00ff00)).status());
            host.drawMain((c, frame) -> {
                c.clear(0xff0000ff);
                assertEquals(REPLAY, cache.drawInto(frame, RED, 2, 2));
                competitor.drawInto(frame, 12, 2, 1);
            });
            assertEquals(1, paint.calls);
            assertTrue(host.pendingPaints.isEmpty());
            assertArrayEquals(new int[]{255,0,0,255}, pixel(main, 2, 13));
            assertArrayEquals(new int[]{0,0,255,255}, pixel(main, 1, 13));
            assertArrayEquals(new int[]{0,0,255,255}, pixel(main, 8, 13));
            assertArrayEquals(new int[]{0,255,0,255}, pixel(main, 13, 13));
            assertEquals(REDRAWN, cache.prepare(RED).status());
            assertEquals(2, paint.calls);
            host.drawMain((c, frame) -> assertEquals(LAYER, cache.drawInto(frame, RED, 0, 0)));
            assertEquals(REUSED, cache.prepare(RED).status());
            assertEquals(REDRAWN, competitor.update(4, c -> c.clear(0)).status());
            host.drawMain((c, frame) -> assertEquals(DIRECT, cache.drawInto(frame, RED, 0, 0)));
            assertEquals(3, paint.calls);
        }
    }

    @Test void evictedCommandsStillBelongToTheirRenderThread() {
        var main = framebuffer(24, 16);
        var paint = new Swatch();
        try (var runtime = AtomLibRuntime.open("ownership"); var bridge = new SkijaRenderBridge(runtime);
             var host = bridge.openHost("one", 256, () -> RenderCapabilities.DIRECT_GL, () -> main);
             var cache = host.createPaintCache("foreground", 8, 8, paint::paint);
             var competitor = host.createLayer("other", 8, 8)) {
            assertEquals(REDRAWN, cache.prepare(RED).status());
            assertEquals(REDRAWN, competitor.update(3, c -> c.clear(0xff00ff00)).status());
            CompletableFuture.runAsync(() -> assertThrows(IllegalStateException.class, cache::close)).join();
            host.drawMain((c, frame) -> assertEquals(REPLAY, cache.drawInto(frame, RED, 0, 0)));
            assertEquals(1, paint.calls);
        }
    }

    @Test void zeroBudgetPreservesTheDestinationAndNeverPublishesOrPaintsDuringPreparation() {
        var main = framebuffer(24, 16);
        var paint = new Swatch();
        try (var runtime = AtomLibRuntime.open("fallback"); var bridge = new SkijaRenderBridge(runtime);
             var host = bridge.openHost("none", 0, () -> RenderCapabilities.DIRECT_GL, () -> main);
             var cache = host.createPaintCache("foreground", 8, 8, paint::paint)) {
            assertEquals(UNAVAILABLE, cache.prepare(GREEN).status());
            assertEquals(0, paint.calls);
            assertTrue(host.pendingPaints.isEmpty());
            bridge.recordFrame(main, (c, frame) ->
                    assertThrows(IllegalStateException.class, () -> cache.drawInto(frame, GREEN, 0, 0)));
            host.drawMain((c, frame) -> {
                c.clear(0xff0000ff);
                c.translate(2, 1);
                c.clipRect(Rect.makeXYWH(0, 0, 6, 8));
                int saved = c.getSaveCount();
                assertEquals(DIRECT, cache.drawInto(frame, GREEN, 4, 2));
                assertEquals(saved, c.getSaveCount());
            });
            assertEquals(1, paint.calls);
            assertArrayEquals(new int[]{0,0,255,255}, pixel(main, 5, 12));
            assertArrayEquals(new int[]{0,255,0,255}, pixel(main, 6, 12));
            assertArrayEquals(new int[]{0,0,255,255}, pixel(main, 8, 12));
            assertArrayEquals(new int[]{0,0,255,255}, pixel(main, 6, 8));
        }
    }

    @Test void failuresInvalidateAndReloadOrHostCloseReleasesPendingCommands() {
        var main = framebuffer(24, 16);
        var paint = new Swatch();
        var failure = new IllegalArgumentException("painter failed");
        try (var runtime = AtomLibRuntime.open("lifetime"); var bridge = new SkijaRenderBridge(runtime);
             var host = bridge.openHost("reload", 256, () -> RenderCapabilities.DIRECT_GL, () -> main);
             var cache = host.<Ink>createPaintCache("foreground", 8, 8, (c, ink) -> {
                 paint.paint(c, ink);
                 if (ink.equals(GREEN)) throw failure;
             })) {
            assertEquals(REDRAWN, cache.prepare(RED).status());
            assertSame(failure, assertThrows(IllegalArgumentException.class, () -> cache.prepare(GREEN)));
            assertEquals(2, paint.calls);
            assertTrue(host.pendingPaints.isEmpty());
            assertEquals(REDRAWN, cache.prepare(RED).status());
            cache.invalidate();
            assertTrue(host.pendingPaints.isEmpty());
            assertEquals(REDRAWN, cache.prepare(RED).status());
            bridge.invalidate();
            assertTrue(host.pendingPaints.isEmpty());
            host.drawMain((c, frame) -> {
                assertEquals(DIRECT, cache.drawInto(frame, RED, 0, 0));
                int saved = c.getSaveCount();
                assertSame(failure, assertThrows(IllegalArgumentException.class, () -> cache.drawInto(frame, GREEN, 2, 2)));
                assertEquals(saved, c.getSaveCount());
                assertThrows(IllegalStateException.class, () -> cache.prepare(RED));
            });
            assertEquals(6, paint.calls);
            assertEquals(REDRAWN, cache.prepare(RED).status());
            assertEquals(1, host.pendingPaints.size());
            host.close();
            assertTrue(host.pendingPaints.isEmpty());
            assertThrows(IllegalStateException.class, () -> cache.prepare(RED));
        }
    }
}
