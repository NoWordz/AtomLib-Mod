// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.AtomLibRuntime;
import com.atom.lib.geometry.Rect;
import io.github.humbleui.skija.Paint;
import org.junit.jupiter.api.Test;
import static org.lwjgl.opengl.GL33C.*;
import static org.junit.jupiter.api.Assertions.*;
import static com.atom.lib.client.render.GpuLayerReuseTest.rgba;

class PresentationCostTest extends HiddenGlFixture {
    private static void copy(FramebufferTarget src, FramebufferTarget dst) {
        glBindFramebuffer(GL_READ_FRAMEBUFFER,src.framebuffer());
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER,dst.framebuffer());
        glBlitFramebuffer(0,0,127,71,0,0,127,71,GL_COLOR_BUFFER_BIT,GL_NEAREST);
    }

    @Test void compareCompleteFramesAcrossFivePresentationPaths() {
        var target = framebuffer(127,71);
        var replacement = framebuffer(127,71);
        try (var runtime = AtomLibRuntime.open("presentation"); var bridge = new SkijaRenderBridge(runtime);
             var host = bridge.openHost("cost", 1<<20, () -> RenderCapabilities.DIRECT_GL, () -> target);
             var full = host.createLayer("full",127,71);
             var small = host.createLayer("local",31,19);
             var paint = new Paint().setColor(0x80ff0000)) {
            for (int i=0; i<3; i++) {
                int bg = new int[]{0xff121212,0xfffafafa,0xff123456}[i];
                int x = 3 + i*45;
                var panel = io.github.humbleui.types.Rect.makeXYWH(x,5,31,19);
                byte[] expected = null;
                for (String path : new String[]{"DIRECT","OVER","REPLACE","CACHED","SCISSORED"}) {
                    host.drawMain((c,f) -> c.clear(bg));
                    if (path.equals("CACHED")) full.update(bg,c -> c.drawRect(panel,paint));
                    if (path.equals("SCISSORED")) small.update(0,c -> c.clear(0x80ff0000));
                    long start = System.nanoTime();
                    if (path.equals("DIRECT")) host.drawMain((c,f) -> c.drawRect(panel,paint));
                    else if (path.equals("REPLACE")) {
                        copy(target, replacement);
                        host.drawGlTarget(replacement, 1, (c,f) -> c.drawRect(panel,paint));
                        copy(replacement, target);
                    } else {
                        boolean local = path.equals("SCISSORED");
                        if (path.equals("OVER")) full.update(~bg,c -> c.drawRect(panel,paint));
                        if (local) assertEquals(LayerUpdate.Status.REUSED,small.update(0,c -> fail()).status());
                        if (path.equals("CACHED")) assertEquals(LayerUpdate.Status.REUSED,full.update(bg,c -> fail()).status());
                        var out = local ? small.compositeGl(target,new Rect(x,5,31,19),1)
                                : full.compositeGl(target,new Rect(0,0,127,71),1);
                        assertEquals(LayerPresentation.Status.DRAWN,out.status(),out.reason());
                    }
                    System.out.println(path + " CPU submission ns=" + (System.nanoTime()-start));
                    if (expected == null) expected = rgba(target);
                    else assertArrayEquals(expected,rgba(target),path);
                }
            }
        }
    }
}
