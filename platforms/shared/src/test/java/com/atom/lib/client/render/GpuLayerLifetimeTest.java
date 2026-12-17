// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.AtomLibRuntime;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.opengl.GL33C.*;
import static com.atom.lib.client.render.LayerUpdate.Status.*;

class GpuLayerLifetimeTest extends HiddenGlFixture {
    @Test void evictedVersionCanFallBackInsideTheSameDestinationFrame() {
        var target = framebuffer(23,15);
        try (var runtime = AtomLibRuntime.open("ready"); var bridge = new SkijaRenderBridge(runtime);
             var host = bridge.openHost("one", 400, () -> RenderCapabilities.DIRECT_GL, () -> target);
             var first = host.createLayer("a",10,10); var second = host.createLayer("b",10,10)) {
            assertFalse(first.isReady(0));
            assertEquals(REDRAWN, first.update(5,c -> c.clear(0xff112233)).status());
            assertTrue(first.isReady(5));
            assertFalse(first.isReady(4));
            assertEquals(REDRAWN, second.update(7,c -> c.clear(0xff445566)).status());
            host.drawMain((canvas,frame) -> {
                assertFalse(first.isReady(5));
                assertThrows(IllegalStateException.class, () -> first.drawInto(frame,0,0,1));
                if (first.isReady(5)) first.drawInto(frame,0,0,1);
                else canvas.clear(0xff112233);
                assertTrue(second.isReady(7));
                second.drawInto(frame,10,0,1);
            });
            assertArrayEquals(new int[]{17,34,51,255},pixel(target,1,14));
            assertArrayEquals(new int[]{68,85,102,255},pixel(target,11,14));
            assertEquals(REDRAWN, first.update(5,c -> {
                assertFalse(first.isReady(5));
                c.clear(0xff112233);
            }).status());
            assertTrue(first.isReady(5));
            bridge.invalidate();
            host.drawMain((canvas,frame) -> assertFalse(first.isReady(5)));
        }
    }

    @Test void vulkanAllocationFailureCancelsTheReservationAndNeverRunsThePainter() {
        var device = new VulkanLayerDevice() {
            int attempts;
            public void checkLayerDevice() {}
            public void beforeHostWork() {}
            public io.github.humbleui.skija.DirectContext layerContext() { return fail(); }
            public io.github.humbleui.skija.Surface allocateLayerSurface(int w, int h) {
                if (++attempts == 1) return null;
                throw new IllegalArgumentException("device limit");
            }
            public void paintLayer(io.github.humbleui.skija.Surface surface,
                                   java.util.function.Consumer<io.github.humbleui.skija.Canvas> paint) { fail(); }
        };
        try (var runtime = AtomLibRuntime.open("allocation"); var bridge = new SkijaRenderBridge(runtime);
             var host = bridge.openHost("vk", 400, () -> RenderCapabilities.GUI_VULKAN, null, () -> device);
             var layer = host.createLayer("a",10,10)) {
            var first = layer.update(1,c -> fail());
            assertEquals(UNAVAILABLE, first.status());
            assertTrue(first.reason().contains("Vulkan"));
            assertFalse(layer.isReady(1));
            var second = layer.update(1,c -> fail());
            assertEquals(UNAVAILABLE, second.status());
            assertTrue(second.reason().contains("device limit"));
            assertEquals(2, device.attempts);
        }
    }

    @Test void boundedLruAndIsolation() {
        var target = framebuffer(12,12);
        try (var runtime = AtomLibRuntime.open("budget"); var bridge = new SkijaRenderBridge(runtime);
             var a = bridge.openHost("same", 800, () -> RenderCapabilities.DIRECT_GL, () -> target);
             var b = bridge.openHost("same", 400, () -> RenderCapabilities.DIRECT_GL, () -> target)) {
            var x = a.createLayer("panel",10,10);
            var y = a.createLayer("panel",10,10);
            var z = a.createLayer("panel",10,10);
            var other = b.createLayer("panel",10,10);
            assertThrows(IllegalArgumentException.class, () -> a.createLayer("overflow",Integer.MAX_VALUE,Integer.MAX_VALUE));
            assertEquals(UNAVAILABLE, a.createLayer("huge",100,100).update(1,c -> fail()).status());
            assertEquals(REDRAWN, x.update(1,c -> {}).status());
            assertEquals(REDRAWN, other.update(1,c -> c.clear(0xffabcdef)).status());
            assertEquals(REDRAWN, y.update(1,c -> {}).status());
            int evicted = y.glTarget().colorTexture();
            assertEquals(REUSED, x.update(1,c -> fail()).status());
            assertEquals(REDRAWN, z.update(1,c -> {}).status());
            assertFalse(glIsTexture(evicted) && z.glTarget().colorTexture() != evicted);
            assertEquals(REUSED, x.update(1,c -> fail()).status());
            assertEquals(REDRAWN, y.update(1,c -> {}).status());
            a.close();
            assertThrows(IllegalStateException.class, () -> x.update(1,c -> fail()));
            assertEquals(REUSED, other.update(1,c -> fail()).status());
            b.drawMain((c,f) -> other.drawInto(f,0,0,1));
            assertArrayEquals(new int[]{171,205,239,255},pixel(target,0,11));
        }
    }

    @Test void publicationRequiresSuccessfulPaintAndMatchingResourceGeneration() {
        var target = framebuffer(23,15);
        try (var runtime = AtomLibRuntime.open("publication"); var bridge = new SkijaRenderBridge(runtime);
             var host = bridge.openHost("user", 1024, () -> RenderCapabilities.DIRECT_GL, () -> target);
             var layer = host.createLayer("ink",16,16)) {
            layer.update(1,c -> c.clear(0xff112233));
            var failure = new IllegalArgumentException("painter");
            assertSame(failure, assertThrows(IllegalArgumentException.class,
                    () -> layer.update(2,c -> { c.clear(0xff558899); throw failure; })));
            host.drawMain((c,f) -> assertThrows(IllegalStateException.class, () -> layer.drawInto(f,0,0,1)));
            assertEquals(REDRAWN, layer.update(1,c -> {}).status());
            bridge.invalidate();
            host.drawMain((c,f) -> assertThrows(IllegalStateException.class, () -> layer.drawInto(f,0,0,1)));
            assertEquals(REDRAWN, layer.update(1,c -> {}).status());
            bridge.recordFrame(target, (c,f) -> assertThrows(IllegalStateException.class, () -> layer.drawInto(f,0,0,1)));
            host.drawMain((c,f) -> {
                layer.drawInto(f,0,0,1);
                assertThrows(IllegalStateException.class, layer::close);
                assertThrows(IllegalStateException.class, () -> layer.update(3,x -> fail()));
            });
            layer.invalidate();
            assertEquals(REDRAWN, layer.update(1,c -> {}).status());
            int texture = layer.glTarget().colorTexture();
            layer.close();
            assertFalse(glIsTexture(texture));
        }
    }
}
