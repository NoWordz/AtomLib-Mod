// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.AtomLibRuntime;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.types.Rect;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.opengl.GL33C.*;

class GpuLayerReuseTest extends HiddenGlFixture {
    static byte[] rgba(FramebufferTarget target) {
        glBindFramebuffer(GL_READ_FRAMEBUFFER, target.framebuffer());
        var bytes = new byte[target.width()*target.height()*4];
        var buf = BufferUtils.createByteBuffer(bytes.length);
        glReadPixels(0,0,target.width(),target.height(),GL_RGBA,GL_UNSIGNED_BYTE,buf);
        buf.get(bytes);
        assertEquals(GL_NO_ERROR, glGetError());
        return bytes;
    }

    @Test void stableForegroundOnChangingBackgroundInOneHundredFrames() throws Exception {
        var main = framebuffer(51, 29);
        var reference = framebuffer(51, 29);
        int[] paints = {0};
        try (var runtime = AtomLibRuntime.open("resident");
             var bridge = new SkijaRenderBridge(runtime);
             var host = bridge.openHost("same", 19*11*4, () -> RenderCapabilities.DIRECT_GL, () -> main);
             var layer = host.createLayer("panel",19,11);
             var paint = new Paint().setColor(0x80ff0000)) {
            var field = GpuLayer.class.getDeclaredField("gl");
            field.setAccessible(true);
            var view = GlLayerStorage.class.getDeclaredField("view");
            view.setAccessible(true);
            Object firstView = null;
            for (int i=0; i<100; i++) {
                int bg = 0xff102000 | i;
                var result = layer.update(17, c -> {
                    paints[0]++;
                    c.drawRect(Rect.makeXYWH(1,2,16,8),paint);
                });
                assertEquals(i==0 ? LayerUpdate.Status.REDRAWN : LayerUpdate.Status.REUSED, result.status(), result.reason());
                assertTrue(glIsTexture(layer.glTarget().colorTexture()));
                host.drawMain((c,f) -> {
                    c.clear(bg);
                    c.translate(2,3);
                    c.clipRect(Rect.makeXYWH(0,0,15,9));
                    layer.drawInto(f, 3,2,1);
                    assertTrue(f.hasPendingImages());
                });
                bridge.draw(reference, c -> {
                    c.clear(bg);
                    c.translate(2,3);
                    c.clipRect(Rect.makeXYWH(0,0,15,9));
                    c.drawRect(Rect.makeXYWH(4,4,16,8),paint);
                });
                Object currentView = view.get(field.get(layer));
                assertNotNull(currentView);
                if (i == 0) firstView = currentView;
                else assertSame(firstView, currentView);
                assertArrayEquals(rgba(reference), rgba(main), "frame "+i);
            }
            assertEquals(1,paints[0]);
            assertEquals(LayerUpdate.Status.REDRAWN, layer.update(18,c -> c.clear(0xff00ff00)).status());
            host.drawMain((c,f) -> layer.drawInto(f, 0,0,1));
            assertTrue(((io.github.humbleui.skija.Image)firstView).isClosed());
            assertNotSame(firstView, view.get(field.get(layer)));
            assertArrayEquals(new int[]{0,255,0,255},pixel(main,0,28));
        }
    }

    @Test void repeatedLayerBorrowIsLocalToOneFrameAndRetiresAfterFailure() {
        var main = framebuffer(12,4);
        try (var rt = AtomLibRuntime.open("repeat"); var bridge = new SkijaRenderBridge(rt);
             var host = bridge.openHost("repeat", 128, () -> RenderCapabilities.DIRECT_GL, () -> main);
             var a = host.createLayer("a",4,4); var b = host.createLayer("b",4,4)) {
            a.update(1,c -> c.clear(0xffff0000));
            b.update(1,c -> c.clear(0xff00ff00));
            host.drawMain((c,f) -> {
                a.drawInto(f,0,0,1);
                a.drawInto(f,4,0,1);
                assertEquals(1,f.pendingImageCount());
                b.drawInto(f,8,0,1);
                assertEquals(2,f.pendingImageCount());
                a.drawInto(f,0,0,1);
                assertEquals(3,f.pendingImageCount()); // A, A, B, A. Only the adjacent hit is shared.
            });
            assertArrayEquals(new int[]{255,0,0,255},pixel(main,5,1));
            assertArrayEquals(new int[]{0,255,0,255},pixel(main,9,1));
            assertThrows(IllegalArgumentException.class, () -> host.drawMain((c,f) -> {
                a.drawInto(f,0,0,1);
                assertEquals(1,f.pendingImageCount());
                throw new IllegalArgumentException("paint");
            }));
            assertEquals(LayerUpdate.Status.REDRAWN,a.update(2,c -> c.clear(0xff0000ff)).status());
            host.drawMain((c,f) -> a.drawInto(f,0,0,1));
            assertArrayEquals(new int[]{0,0,255,255},pixel(main,1,1));
        }
    }

    @Test void deferredCleanupAfterSimulatedSubmitFailureAndThrowingRelease() {
        var main = framebuffer(4,4);
        try (var rt = AtomLibRuntime.open("release"); var bridge = new SkijaRenderBridge(rt);
             var host = bridge.openHost("test",64,() -> RenderCapabilities.DIRECT_GL,() -> main);
             var layer = host.createLayer("tile",4,4);
             var raster = io.github.humbleui.skija.Surface.makeRasterN32Premul(4,4)) {
            layer.update(1,c -> c.clear(0xffff0000));
            host.drawMain((c,f) -> {
                // Inject the failure at the deferred-release boundary without losing the real GL context.
                var failed = new BorrowedFrame(f.context(),f.backendRenderTarget(),f.surface());
                layer.drawInto(failed,0,0,1);
                layer.drawInto(failed,0,0,1);
                assertEquals(1,failed.pendingImageCount());
                failed.invalidate();
                failed.releasePendingImages(new IllegalStateException("submit"));
                assertFalse(failed.hasPendingImages());
                assertFalse(layer.canRetire());
            });
            assertEquals(LayerUpdate.Status.REDRAWN,layer.update(2,c -> c.clear(0xff00ff00)).status());
            var problem = new IllegalArgumentException("release");
            var first = raster.makeImageSnapshot();
            var second = raster.makeImageSnapshot();
            var releases = new StringBuilder();
            assertSame(problem,assertThrows(IllegalArgumentException.class,() -> host.drawMain((c,f) -> {
                f.releaseAfterSubmit(first,() -> {throw problem;});
                layer.drawInto(f,0,0,1);
                layer.drawInto(f,0,0,1);
                f.releaseAfterSubmit(second,() -> releases.append("done"));
            })));
            assertTrue(first.isClosed() && second.isClosed());
            assertEquals("done",releases.toString());
            assertTrue(layer.canRetire());
        }
    }
}
