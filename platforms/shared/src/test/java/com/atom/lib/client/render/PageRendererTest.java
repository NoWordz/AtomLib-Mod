// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.AtomLibRuntime;
import com.atom.lib.geometry.Viewport;
import com.atom.lib.layout.*;
import io.github.humbleui.skija.Paint;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PageRendererTest extends HiddenGlFixture {
    private static final NodeId ROW = new NodeId("row");
    private static final Viewport VIEW = new Viewport(20, 12, 2);
    private static final LayoutTree TREE = new LayoutTree(new LayoutNode(new NodeId("root"),
            LayoutStyle.column().padding(2), List.of(LayoutNode.leaf(ROW.value(),
            LayoutStyle.row().size(Length.auto(), Length.points(6)), null, 0)), null, 0));

    @Test void sharedGeometryScalesDynamicInkAndSupportsExternalTarget() {
        var main = framebuffer(48, 32);
        var external = framebuffer(48, 32);
        try (var rt = AtomLibRuntime.open("page"); var bridge = new SkijaRenderBridge(rt);
             var host = bridge.openHost("screen", 0, () -> RenderCapabilities.DIRECT_GL, () -> main);
             var page = host.createPageRenderer("settings")) {
            assertThrows(IllegalStateException.class, page::drawMain);
            int[] calls = {0};
            var plans = new PageRenderer.Plan[1];
            var geometry = page.prepare(TREE, VIEW, plan -> {
                plans[0] = plan;
                plan.draw((c, frame) -> {
                    assertSame(page.frame(), frame);
                    assertSame(plan.frame(), frame);
                    calls[0]++;
                    c.drawColor(0xff0000ff);
                    c.translate(100, 100);
                });
                plan.draw((c, frame) -> {
                    var r = frame.box(ROW).border();
                    try (var p = new Paint().setColor(0xffff0000)) {
                        c.drawRect(io.github.humbleui.types.Rect.makeXYWH(r.x(),r.y(),r.width(),r.height()),p);
                    }
                });
            });
            assertSame(geometry, page.frame());
            assertEquals(0, calls[0]);
            assertThrows(IllegalStateException.class, () -> plans[0].draw((c, f) -> fail()));
            assertEquals(2, geometry.box(ROW).border().x());
            assertEquals(16, geometry.box(ROW).border().width());
            page.drawMain();
            host.drawGlTarget(external, 1, (canvas, frame) -> {
                int before = canvas.getSaveCount();
                page.drawInto(frame);
                assertEquals(before, canvas.getSaveCount());
            });
            assertEquals(2, calls[0]);
            assertArrayEquals(GpuLayerReuseTest.rgba(main), GpuLayerReuseTest.rgba(external));
            assertArrayEquals(new int[]{255,0,0,255}, pixel(main,4,27));
            assertArrayEquals(new int[]{0,0,255,255}, pixel(main,3,27));
            assertArrayEquals(new int[4], pixel(main,40,27));
            host.releaseGlTarget(external.identity(),1);
        }
    }

    @Test void failureDoesNotLeakClipsOrPublishAnIncompletePlan() {
        var main = framebuffer(42, 28);
        try (var rt = AtomLibRuntime.open("page"); var bridge = new SkijaRenderBridge(rt);
             var host = bridge.openHost("same", 0, () -> RenderCapabilities.DIRECT_GL, () -> main);
             var page = host.createPageRenderer("test")) {
            var bad = new IllegalArgumentException("failed");
            page.prepare(TREE, VIEW, p -> p.draw((c, f) -> {
                c.save();
                c.translate(7, 4);
                throw bad;
            }));
            host.drawMain((c, frame) -> {
                int saved = c.getSaveCount();
                assertSame(bad, assertThrows(IllegalArgumentException.class, () -> page.drawInto(frame)));
                assertEquals(saved, c.getSaveCount());
                assertThrows(IllegalStateException.class, () -> page.prepare(TREE, VIEW, p -> fail()));
                assertThrows(IllegalStateException.class, page::close);
            });
            assertSame(bad, assertThrows(IllegalArgumentException.class, () ->
                    page.prepare(TREE, VIEW, p -> { throw bad; })));
            assertThrows(IllegalStateException.class, page::frame);
            page.prepare(TREE, VIEW, p -> p.draw((c, f) -> c.clear(0xff00ff00)));
            page.drawMain();
            assertArrayEquals(new int[]{0,255,0,255}, pixel(main,0,27));
            host.close();
            assertThrows(IllegalStateException.class, page::frame);
            page.close();
        }
    }
}
