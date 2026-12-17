// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.AtomLibRuntime;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import java.util.concurrent.CompletableFuture;

class RenderHostIsolationTest extends HiddenGlFixture {
    @Test void sameNameHostsShareOneContextButNotLifecycle() {
        var main = framebuffer(32, 21);
        var frames = new BorrowedFrame[1];
        try (var runtime = AtomLibRuntime.open("isolation"); var bridge = new SkijaRenderBridge(runtime)) {
            var a = bridge.openHost("same", 0, () -> RenderCapabilities.DIRECT_GL, () -> main);
            var b = bridge.openHost("same", 0, () -> RenderCapabilities.DIRECT_GL, () -> main);
            var ctx = bridge.withContext(c -> c);
            a.drawMain((c, f) -> {
                assertSame(ctx, f.context());
                frames[0] = f;
                assertThrows(IllegalStateException.class, b::close);
                assertThrows(IllegalStateException.class, () -> b.drawMain((x,y) -> fail()));
            });
            CompletableFuture.runAsync(() -> assertThrows(IllegalStateException.class, a::close)).join();
            assertThrows(IllegalStateException.class, frames[0]::context);
            a.close();
            assertThrows(IllegalStateException.class, a::capabilities);
            assertThrows(ArithmeticException.class, () -> b.drawMain((c,f) -> { throw new ArithmeticException(); }));
            b.drawMain((c,f) -> { assertSame(ctx, f.context()); c.clear(0xff112233); });
            assertArrayEquals(new int[]{17,34,51,255}, pixel(main, 0, 0));
            bridge.close();
            assertThrows(IllegalStateException.class, b::capabilities);
            try (var next = new SkijaRenderBridge(runtime)) { next.prepare(main); }
        }
    }

    @Test void conflictsReportHowToShareWithoutStealingOwnership() {
        var main = framebuffer(32, 21);
        var other = framebuffer(17, 12);
        try (var runtime = AtomLibRuntime.open("owners")) {
            for (boolean reverse : new boolean[]{false, true}) {
                for (boolean lease : new boolean[]{false, true}) {
                    try (var a = new SkijaRenderBridge(runtime); var b = new SkijaRenderBridge(runtime)) {
                        var first = reverse ? other : main;
                        var next = reverse ? main : other;
                        a.draw(first, c -> c.clear(0xff123456));
                        var error = assertThrows(IllegalStateException.class, () -> {
                            if (lease) b.withContext(c -> null);
                            else b.draw(next, c -> fail());
                        });
                        assertTrue(error.getMessage().contains("MinecraftRenderBridge.openHost"), error.getMessage());
                        assertArrayEquals(new int[]{18,52,86,255}, pixel(first, 3, 4));
                    }
                }
            }
        }
    }
}
