// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.AtomLibRuntime;
import com.atom.lib.geometry.Rect;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.RuntimeEffect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Tag;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.opengl.GL33C.*;
import static com.atom.lib.client.render.GpuLayerReuseTest.rgba;

class HybridCompositionTest extends HiddenGlFixture {
    @Override protected int contextMinorVersion() { return 2; }

    @Test void clipsToDestinationAndExistingScissorOnOddTargetsWithSkSL() {
        var dest = framebuffer(37,19);
        var reference = framebuffer(37,19);
        var third = framebuffer(4,4);
        try (var runtime = AtomLibRuntime.open("hybrid"); var bridge = new SkijaRenderBridge(runtime);
             var host = bridge.openHost("mixed", 4096, () -> RenderCapabilities.DIRECT_GL, () -> dest);
             var layer = host.createLayer("ink", 13,9);
             var effect = RuntimeEffect.makeForShader("half4 main(float2 p) {return p.y < 4 ? half4(1,0,0,1) : half4(0,1,0,1);}");
             var shader = effect.makeShader(null,null);
             var paint = new Paint().setShader(shader)) {
            for (float opacity : new float[]{.5f,.25f,.7f,1}) for (int x : new int[]{-3,1,26}) {
                layer.update(1,c -> c.drawRect(io.github.humbleui.types.Rect.makeWH(13,9), paint));
                for (var target : new FramebufferTarget[]{dest,reference}) {
                    glBindFramebuffer(GL_FRAMEBUFFER,target.framebuffer());
                    glDisable(GL_SCISSOR_TEST);
                    glClearColor(.25f,.5f,.75f,0);
                    glClear(GL_COLOR_BUFFER_BIT);
                }
                glBindFramebuffer(GL_FRAMEBUFFER, third.framebuffer());
                glEnable(GL_SCISSOR_TEST);
                glScissor(2,1,33,6);
                glViewport(2,3,6,7);
                glEnable(GL_DEPTH_TEST);
                glEnable(GL_CULL_FACE);
                glDisable(GL_BLEND);
                glActiveTexture(GL_TEXTURE3);
                int pbo = buffer();
                glBindBuffer(GL_PIXEL_UNPACK_BUFFER,pbo);
                var result = layer.compositeGl(dest, new Rect(x,12,13,9),opacity);
                assertEquals(LayerPresentation.Status.DRAWN,result.status(),result.reason());
                assertEquals(third.framebuffer(),glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING));
                assertEquals(GL_TEXTURE3,glGetInteger(GL_ACTIVE_TEXTURE));
                assertEquals(pbo,glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING));
                assertTrue(glIsEnabled(GL_SCISSOR_TEST));
                assertTrue(glIsEnabled(GL_DEPTH_TEST));
                assertTrue(glIsEnabled(GL_CULL_FACE));
                assertFalse(glIsEnabled(GL_BLEND));
                var box = new int[4];
                glGetIntegerv(GL_VIEWPORT,box);
                assertArrayEquals(new int[]{2,3,6,7},box);
                glGetIntegerv(GL_SCISSOR_BOX,box);
                assertArrayEquals(new int[]{2,1,33,6},box);
                bridge.drawFrame(reference,(c,f) -> {
                    c.clipRect(io.github.humbleui.types.Rect.makeXYWH(2,12,33,6));
                    layer.drawInto(f,x,12,opacity);
                    assertThrows(IllegalStateException.class, () -> layer.compositeGl(dest,new Rect(x,12,13,9),1));
                });
                assertArrayEquals(rgba(reference),rgba(dest),"x="+x+" opacity="+opacity);
            }
            var before = rgba(dest);
            assertThrows(IllegalArgumentException.class, () -> layer.compositeGl(layer.glTarget(),new Rect(0,0,13,9),1));
            assertThrows(IllegalArgumentException.class, () -> layer.compositeGl(dest,new Rect(0,0,12,9),1));
            bridge.invalidate();
            assertEquals(LayerPresentation.Status.SKIPPED,layer.compositeGl(dest,new Rect(0,0,13,9),1).status());
            assertArrayEquals(before, rgba(dest));
        }
    }

    @Test void realGlyphsMatchBothGpuExitsAndRebuildAfterFontReload() {
        var dest = framebuffer(127,71);
        var ref = framebuffer(127,71);
        try (var runtime = AtomLibRuntime.open("text"); var bridge = new SkijaRenderBridge(runtime);
             var fonts = new com.atom.lib.font.FontRegistry(runtime);
             var host = bridge.openHost("glyph", 32768, () -> RenderCapabilities.DIRECT_GL, () -> ref);
             var layer = host.createLayer("words",96,32); var paint = new Paint().setColor(0xffeecc88)) {
            fonts.registerDefaults();
            for (int pass=0; pass<2; pass++) {
                if (pass == 1) { fonts.reload(); bridge.invalidate(); }
                try (var font = fonts.openFont(com.atom.lib.font.FontRegistry.DEFAULT_REGULAR, 16, "A")) {
                    assertEquals(LayerUpdate.Status.REDRAWN,
                            layer.update(1,c -> c.drawString("AtomLib",1,20,font,paint)).status());
                    for (int bg : new int[]{0xff111111,0xffcccccc}) {
                        bridge.draw(dest,c -> c.clear(bg));
                        var blank = rgba(dest);
                        assertEquals(LayerPresentation.Status.DRAWN,layer.compositeGl(dest,new Rect(3,4,96,32),1).status());
                        host.drawMain((c,f) -> { c.clear(bg); layer.drawInto(f,3,4,1); });
                        assertFalse(java.util.Arrays.equals(blank,rgba(dest)));
                        assertArrayEquals(rgba(ref),rgba(dest));
                    }
                }
            }
        }
    }

    @Test @Tag("broken-shader") void failedProgramLeavesDestinationAvailableForSkija() {
        var dest = framebuffer(21,19);
        try (var runtime = AtomLibRuntime.open("broken-layer"); var bridge = new SkijaRenderBridge(runtime);
             var host = bridge.openHost("broken", 1024, () -> RenderCapabilities.DIRECT_GL, () -> dest);
             var layer = host.createLayer("ink", 8,8)) {
            layer.update(1,c -> c.clear(0xff112233));
            var result = layer.compositeGl(dest,new Rect(0,0,8,8),1);
            assertEquals(LayerPresentation.Status.SKIPPED,result.status());
            assertTrue(result.reason().contains("compile failed"),result.reason());
            assertArrayEquals(new byte[21*19*4],rgba(dest));
            host.drawMain((c,f) -> layer.drawInto(f,0,0,1));
            assertArrayEquals(new int[]{17,34,51,255},pixel(dest,0,18));
        }
    }
}
