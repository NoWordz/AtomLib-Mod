// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.AtomLibRuntime;
import io.github.humbleui.skija.Surface;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.opengl.GL33C.*;

class ExternalTargetTest extends HiddenGlFixture {
    @Test void generationsAndHostOwnershipAcrossBothOrders() {
        var main = framebuffer(39, 25);
        var ext = framebuffer(21, 13);
        var bound = framebuffer(8, 6);
        try (var runtime = AtomLibRuntime.open("external");
             var bridge = new SkijaRenderBridge(runtime);
             var host = bridge.openHost("host", 0, () -> RenderCapabilities.DIRECT_GL, () -> main);
             var second = bridge.openHost("host", 0, () -> RenderCapabilities.DIRECT_GL, () -> main)) {
            var previous = new Surface[1];
            for (int i=0; i<3; i++) {
                int generation = i;
                host.drawGlTarget(ext, i, (c,f) -> {
                    previous[0] = f.surface();
                    c.clear(0xffaabbcc);
                    assertThrows(IllegalStateException.class, () -> host.releaseGlTarget(ext.identity(), generation));
                });
                if (i>0) host.releaseGlTarget(ext.identity(), i-1);
                assertFalse(previous[0].isClosed());
                assertThrows(IllegalStateException.class, () -> second.drawGlTarget(ext, generation, (c,f) -> fail()));
                host.releaseGlTarget(ext.identity(), i);
                assertTrue(previous[0].isClosed());
                host.drawMain((c,f) -> c.clear(0xff123456));
                assertEquals(bound.framebuffer(), glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING));
                assertArrayEquals(new int[]{170,187,204,255}, pixel(ext, 20, 12));
                assertArrayEquals(new int[]{18,52,86,255}, pixel(main, 38, 24));
            }
            glBindFramebuffer(GL_FRAMEBUFFER, ext.framebuffer());
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_STENCIL_ATTACHMENT, GL_RENDERBUFFER, 0);
            second.drawGlTarget(ext, 3, (c,f) -> c.clear(0xff001122));
            second.close();
            assertTrue(glIsFramebuffer(ext.framebuffer()));
            assertTrue(glIsTexture(ext.colorTexture()));
            assertArrayEquals(new int[]{0,17,34,255}, pixel(ext, 0, 0));
        }
    }

    @Test void revalidatesWarmTargetBeforeWritingAndRestoresStateOnFailure() {
        var ext = framebuffer(18, 13);
        var alt = framebuffer(18, 13);
        var bound = framebuffer(9, 7);
        try (var runtime = AtomLibRuntime.open("external-errors"); var bridge = new SkijaRenderBridge(runtime);
             var host = bridge.openHost("user", 0, () -> RenderCapabilities.GUI_GL, null)) {
            host.drawGlTarget(ext, 0, (c,f) -> c.clear(0xff112233));
            glBindFramebuffer(GL_FRAMEBUFFER, ext.framebuffer());
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, alt.colorTexture(), 0);
            glBindFramebuffer(GL_FRAMEBUFFER, bound.framebuffer());
            glViewport(1,2,3,4);
            glEnable(GL_SCISSOR_TEST);
            glScissor(2,1,2,3);
            glColorMask(true,false,true,false);
            glEnable(GL_BLEND);
            glActiveTexture(GL_TEXTURE3);
            int pbo = buffer();
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, pbo);
            assertThrows(IllegalArgumentException.class, () -> host.drawGlTarget(ext, 0, (c,f) -> fail()));
            assertThrows(IllegalArgumentException.class, () -> host.drawGlTarget(
                    new FramebufferTarget(new Object(),alt.framebuffer(),alt.colorTexture(),19,13),0,(c,f) -> fail()));
            assertThrows(ArithmeticException.class, () -> host.drawGlTarget(alt, 0, (c,f) -> { throw new ArithmeticException(); }));
            assertEquals(bound.framebuffer(), glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(bound.framebuffer(), glGetInteger(GL_READ_FRAMEBUFFER_BINDING));
            int[] box = new int[4];
            glGetIntegerv(GL_VIEWPORT, box);
            assertArrayEquals(new int[]{1,2,3,4}, box);
            glGetIntegerv(GL_SCISSOR_BOX, box);
            assertArrayEquals(new int[]{2,1,2,3}, box);
            glGetIntegerv(GL_COLOR_WRITEMASK, box);
            assertArrayEquals(new int[]{1,0,1,0}, box);
            assertTrue(glIsEnabled(GL_SCISSOR_TEST));
            assertTrue(glIsEnabled(GL_BLEND));
            assertEquals(GL_TEXTURE3, glGetInteger(GL_ACTIVE_TEXTURE));
            assertEquals(pbo, glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING));
            assertArrayEquals(new int[4], pixel(alt, 0, 0));
        }
    }

    @Test void unsupportedBackendRejectsBeforeGlOrMainTargetLookup() {
        try (var runtime = AtomLibRuntime.open("modern"); var bridge = new SkijaRenderBridge(runtime);
             var host = bridge.openHost("user", 0, () -> RenderCapabilities.GUI_VULKAN, null)) {
            assertThrows(IllegalStateException.class, () -> host.drawMain((c,f) -> fail()));
            assertThrows(UnsupportedOperationException.class, () -> host.drawGlTarget(
                    new FramebufferTarget(this, 1, 1, 1, 1),0,(c,f) -> fail()));
            assertEquals(GL_NO_ERROR, glGetError());
        }
    }
}
