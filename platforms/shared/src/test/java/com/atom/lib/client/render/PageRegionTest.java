// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.AtomLibRuntime;
import com.atom.lib.geometry.Rect;
import com.atom.lib.geometry.Viewport;
import com.atom.lib.layout.*;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Paint;
import java.nio.file.Path;
import java.util.List;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PageRegionTest extends HiddenGlFixture {
    private static final NodeId A = new NodeId("a"), B = new NodeId("b");
    private static final Viewport VIEW = new Viewport(48, 24, 1);
    private static final int BG = 0xff112233, RED = 0xffff0000, GREEN = 0xff00ff00;
    private static final long TILE = 12 * 10 * 4;

    private static LayoutStyle tile(float w) {
        return LayoutStyle.column().size(Length.points(w), Length.points(10)).flex(0, 0, Length.auto());
    }

    private static LayoutTree tree(float x, float width) {
        return new LayoutTree(new LayoutNode(new NodeId("root"), LayoutStyle.row(), List.of(
                LayoutNode.leaf("a",tile(width).margin(new Edges(2, 1, 0, x)),null,0),
                LayoutNode.leaf("b",tile(12).margin(new Edges(2, 0, 0, 0)),null,0)),null,0));
    }

    private static void ink(Canvas c, Rect r, int color) {
        try (var p = new Paint().setColor(color).setAntiAlias(true)) {
            c.drawRect(io.github.humbleui.types.Rect.makeXYWH(-1, -1, r.width()+2, r.height()+2),p);
            c.drawCircle(3.5f, 4.5f, 2.25f, p.setColor(0xff3070dd));
        }
    }

    private static final class Counter implements PageRenderer.RegionPainter<Integer> {
        int calls;
        @Override public void paint(Canvas c, Rect r, Integer color) {
            calls++;
            ink(c, r, color);
        }
    }

    // Full repaint from the absolute presentation boxes. No page cache or replay here.
    private static void direct(Canvas c, PresentationFrame frame, NodeId node, int color) {
        if (!frame.contains(node)) return;
        var box = frame.box(node);
        var r = box.border();
        var clip = r.intersect(box.clip());
        int saved = c.save();
        try {
            c.clipRect(io.github.humbleui.types.Rect.makeXYWH(clip.x(),clip.y(),clip.width(),clip.height()));
            c.translate(r.x(),r.y());
            // Full repaint of a transparent group. Blending its overlapping primitives into
            // the destination separately introduces another rounding order at AA edges.
            c.saveLayerAlpha(io.github.humbleui.types.Rect.makeWH(r.width(),r.height()),255);
            ink(c, new Rect(0,0,r.width(),r.height()), color);
        } finally { c.restoreToCount(saved); }
    }

    private static void compare(FramebufferTarget reference, FramebufferTarget target) {
        assertArrayEquals(GpuLayerReuseTest.rgba(reference), GpuLayerReuseTest.rgba(target));
    }

    @Test void snapshotIdentityAndOnlyChangedInkRepaintsAcrossPositionSizeDensityAndReload() {
        var target = framebuffer(96,48);
        var reference = framebuffer(96,48);
        var a = new Counter();
        var b = new Counter();
        try (var rt = AtomLibRuntime.open("regions"); var bridge = new SkijaRenderBridge(rt);
             var host = bridge.openHost("same", 8192, () -> RenderCapabilities.DIRECT_GL, () -> target);
             var page = host.createPageRenderer("one")) {
            var first = page.region(A,a);
            var second = page.region(B,b);
            var initial = tree(2,12);
            var dense = new Viewport(48,24,2);
            record Step(LayoutTree tree, Viewport view, int color, int callsA, int callsB) {}
            var steps = List.of(new Step(initial,VIEW,RED,1,1), new Step(initial,VIEW,RED,1,1),
                    new Step(tree(2,12),VIEW,GREEN,2,1), new Step(tree(4,12),VIEW,GREEN,2,1),
                    new Step(tree(4.5f,12),VIEW,GREEN,3,2), new Step(tree(5.5f,12),VIEW,GREEN,3,2),
                    new Step(tree(5.5f,13),VIEW,GREEN,4,2), new Step(tree(5.5f,13),dense,GREEN,5,3),
                    new Step(tree(5.5f,13),dense,GREEN,6,4));
            PresentationFrame initialFrame = null;
            int[] dynamic = {0};
            for (int i = 0; i < steps.size(); i++) {
                var step = steps.get(i);
                if (i == steps.size()-1) bridge.invalidate();
                int background = BG+i;
                var frame = page.prepare(step.tree,step.view,plan -> {
                    plan.draw((c,f) -> { c.clear(background); dynamic[0]++; });
                    plan.region(first,step.color);
                    plan.region(second,0x802277cc);
                });
                if (i == 0) initialFrame = frame;
                if (i == 1 || i == 2) assertSame(initialFrame,frame);
                if (i == 3) assertNotSame(initialFrame,frame);
                page.drawMain();
                bridge.draw(reference,c -> {
                    c.clear(0);
                    c.scale(step.view.pixelsPerUnit(),step.view.pixelsPerUnit());
                    c.clipRect(io.github.humbleui.types.Rect.makeWH(48,24));
                    c.clear(background);
                    direct(c,frame,A,step.color);
                    direct(c,frame,B,0x802277cc);
                });
                compare(reference,target);
                assertEquals(step.callsA,a.calls,"a step "+i);
                assertEquals(step.callsB,b.calls,"b step "+i);
                assertEquals(i+1,dynamic[0]);
            }
        }
    }

    @Test void pageBudgetKeepsOneResidentAcrossReorderingAndNeverDoublePaints() {
        var target = framebuffer(48,24);
        var reference = framebuffer(48,24);
        var a = new Counter();
        var b = new Counter();
        try (var rt = AtomLibRuntime.open("budget"); var bridge = new SkijaRenderBridge(rt);
             var host = bridge.openHost("one", TILE, () -> RenderCapabilities.DIRECT_GL, () -> target);
             var page = host.createPageRenderer("one")) {
            var first = page.region(A,a);
            var second = page.region(B,b);
            var tree = tree(1,12);
            for (int i=0; i<12; i++) {
                boolean reverse = (i&1) != 0;
                var frame = page.prepare(tree,VIEW,plan -> {
                    plan.draw((c,f) -> c.clear(BG));
                    if (reverse) plan.region(second,GREEN);
                    plan.region(first,RED);
                    if (!reverse) plan.region(second,GREEN);
                });
                assertEquals(1,a.calls);
                assertEquals(i,b.calls,"overflow must not render offscreen");
                page.drawMain();
                assertEquals(i+1,b.calls);
                bridge.draw(reference,c -> {
                    c.clear(BG);
                    direct(c,frame,A,RED);
                    direct(c,frame,B,GREEN);
                });
                compare(reference,target);
            }
            page.prepare(tree,VIEW,p -> p.region(second,GREEN));
            assertEquals(13,b.calls,"freed budget available during prepare");
            page.drawMain();
            assertEquals(13,b.calls);
        }
    }

    private static LayoutTree clipped(float width, boolean hidden) {
        var clip = new LayoutNode(new NodeId("clip"),tile(width).behavior(false,hidden,true,false),
                List.of(LayoutNode.leaf("a",tile(12),null,0)),null,0);
        return new LayoutTree(new LayoutNode(new NodeId("root"), LayoutStyle.row(), List.of(clip),null,0));
    }

    @Test void overlapOrderClipHiddenAndRemovalNeverBakeThePreviousBackground() {
        var target = framebuffer(48,24);
        var reference = framebuffer(48,24);
        var a = new Counter();
        var b = new Counter();
        try (var rt = AtomLibRuntime.open("overlap"); var bridge = new SkijaRenderBridge(rt);
             var host = bridge.openHost("one", 2*TILE, () -> RenderCapabilities.DIRECT_GL, () -> target);
             var page = host.createPageRenderer("one")) {
            var bottom = page.region(A,a);
            var top = page.region(A,b);
            for (int i=0; i<6; i++) {
                boolean reverse = i==1, hidden = i==3, remove = i==5;
                var frame = page.prepare(clipped(i<2?12:7,hidden),VIEW,plan -> {
                    plan.draw((c,f) -> c.clear(BG));
                    if (reverse) plan.region(top,0x8000ff00);
                    if (!remove) plan.region(bottom,RED);
                    if (!reverse) plan.region(top,0x8000ff00);
                });
                page.drawMain();
                bridge.draw(reference,c -> {
                    c.clear(BG);
                    if (reverse) direct(c,frame,A,0x8000ff00);
                    if (!remove) direct(c,frame,A,RED);
                    if (!reverse) direct(c,frame,A,0x8000ff00);
                });
                compare(reference,target);
                assertEquals(new int[]{1,1,2,2,3,3}[i],a.calls);
                assertEquals(a.calls,b.calls);
            }
        }
    }

    @Test void fractionalYAndPartiallyClippedInkAgreeWithFullRepaintAtBothBudgets() {
        var target = framebuffer(48,24);
        var reference = framebuffer(48,24);
        try (var rt = AtomLibRuntime.open("clipping"); var bridge = new SkijaRenderBridge(rt)) {
            for (long budget : new long[]{0, 4096}) {
                try (var host = bridge.openHost("clip", budget, () -> RenderCapabilities.DIRECT_GL, () -> target);
                     var page = host.createPageRenderer("page")) {
                    var counter = new Counter();
                    var region = page.region(A,counter);
                    float[] offsets = {2.5f, 3.5f, 3.25f, 3.75f, 4.75f};
                    int[] paints = {1,1,2,3,3};
                    for (int i=0; i<offsets.length; i++) {
                        var parent = LayoutStyle.column().size(Length.points(8), Length.points(7))
                                .margin(new Edges(offsets[i],0,0,3.5f)).behavior(false,false,true,false);
                        var node = LayoutNode.leaf("a",tile(12).margin(new Edges(-1,0,0,-1)),null,0);
                        var clip = new LayoutNode(new NodeId("crop"),parent,List.of(node),null,0);
                        var tree = new LayoutTree(new LayoutNode(new NodeId("root"),LayoutStyle.column(),List.of(clip),null,0));
                        var frame = page.prepare(tree,VIEW,plan -> {
                            plan.draw((c,f) -> c.clear(BG));
                            plan.region(region,0x802277cc);
                        });
                        assertEquals(offsets[i]-1, frame.box(A).border().y());
                        assertEquals(7, frame.box(A).clip().height());
                        page.drawMain();
                        bridge.draw(reference,c -> {
                            c.clear(BG);
                            direct(c,frame,A,0x802277cc);
                        });
                        compare(reference,target);
                        assertEquals(budget == 0 ? i+1 : paints[i],counter.calls);
                    }
                }
            }
        }
    }

    @Test void sameNamesDifferentHostsFailureAndReloadCannotExposeStaleInk() {
        var main = framebuffer(48,24);
        var external = framebuffer(48,24);
        var tree = tree(1,12);
        var a = new Counter();
        var b = new Counter();
        var failure = new IllegalArgumentException("interrupted region");
        try (var rt = AtomLibRuntime.open("isolation"); var bridge = new SkijaRenderBridge(rt);
             var left = bridge.openHost("same", TILE*2, () -> RenderCapabilities.DIRECT_GL, () -> main);
             var right = bridge.openHost("same", TILE, () -> RenderCapabilities.GUI_GL, null);
             var one = left.createPageRenderer("page"); var two = right.createPageRenderer("page")) {
            var first = one.region(A,a);
            var second = two.region(A,b);
            var broken = one.<Integer>region(B,(c,r,color) -> { throw failure; });
            assertThrows(IllegalArgumentException.class, () -> one.prepare(tree,VIEW,p -> p.region(second,RED)));
            assertThrows(IllegalArgumentException.class, () -> one.prepare(tree,VIEW,p -> {
                p.region(first,RED);
                p.region(first,GREEN);
            }));
            assertEquals(0, a.calls);
            one.prepare(tree,VIEW,p -> p.region(first,RED));
            two.prepare(tree,VIEW,p -> p.region(second,GREEN));
            assertThrows(IllegalStateException.class,two::drawMain);
            one.drawMain();
            right.drawGlTarget(external,1,(c,f) -> two.drawInto(f));
            assertArrayEquals(new int[]{255,0,0,255},pixel(main,1,21));
            assertArrayEquals(new int[]{0,255,0,255},pixel(external,1,21));
            assertSame(failure, assertThrows(IllegalArgumentException.class, () -> one.prepare(tree,VIEW,p -> {
                p.region(first,GREEN);
                p.region(broken,RED);
            })));
            assertEquals(2,a.calls);
            assertThrows(IllegalStateException.class,one::drawMain);
            assertArrayEquals(new int[]{255,0,0,255},pixel(main,1,21));
            assertTrue(left.pendingPaints.isEmpty());
            one.prepare(tree,VIEW,p -> p.region(first,RED));
            one.drawMain();
            assertEquals(3,a.calls);
            left.close();
            assertTrue(left.pages.isEmpty());
            assertThrows(IllegalStateException.class,one::frame);
            two.prepare(tree,VIEW,p -> p.region(second,GREEN));
            right.drawGlTarget(external,1,(c,f) -> two.drawInto(f));
            assertEquals(1,b.calls);
            bridge.invalidate();
            two.prepare(tree,VIEW,p -> p.region(second,GREEN));
            right.drawGlTarget(external,1,(c,f) -> two.drawInto(f));
            assertEquals(2,b.calls);
            right.releaseGlTarget(external.identity(),1);
        }
    }

    @Test void exactThemeEqualityAndEvictionBetweenPrepareAndDraw() {
        var target = framebuffer(48,24);
        var tree = tree(1,12);
        int[] calls = {0};
        record Theme(String name) {}
        var first = new Theme("Aa");
        var next = new Theme("BB");
        assertEquals(first.hashCode(),next.hashCode());
        try (var rt = AtomLibRuntime.open("theme"); var bridge = new SkijaRenderBridge(rt);
             var host = bridge.openHost("shared",TILE,() -> RenderCapabilities.DIRECT_GL, () -> target);
             var page = host.createPageRenderer("theme"); var other = host.createLayer("other",12,10)) {
            var region = page.<Theme>region(A,(c,r,s) -> {
                calls[0]++;
                ink(c,r,s.equals(first) ? RED : GREEN);
            });
            page.prepare(tree,VIEW,p -> p.region(region,first));
            page.drawMain();
            page.prepare(tree,VIEW,p -> p.region(region,new Theme("Aa")));
            page.drawMain();
            assertEquals(1,calls[0]);
            page.prepare(tree,VIEW,p -> p.region(region,next));
            assertEquals(LayerUpdate.Status.REDRAWN,other.update(1,c -> c.clear(0)).status());
            page.drawMain();
            assertEquals(2,calls[0]);
            assertArrayEquals(new int[]{0,255,0,255},pixel(target,1,21));
            page.close();
            assertTrue(host.pages.isEmpty());
            assertTrue(host.pendingPaints.isEmpty());
        }
    }

    @Test void pageBudgetIsReportedOnlyWhenDiagnosticsAreEnabled(@TempDir Path directory) throws Exception {
        var target = framebuffer(48,24);
        var tree = tree(1,12);
        try (var rt = AtomLibRuntime.open("diagnostics"); var bridge = new SkijaRenderBridge(rt);
             var host = bridge.openHost("page",TILE,() -> RenderCapabilities.DIRECT_GL, () -> target);
             var page = host.createPageRenderer("demo")) {
            var a = page.region(A,new Counter());
            var b = page.region(B,new Counter());
            for (boolean enabled : new boolean[]{false,true}) {
                var file = directory.resolve(enabled+".jfr");
                try (var recording = new Recording()) {
                    if (enabled) recording.enable("com.atomlib.GpuLayer");
                    recording.start();
                    page.prepare(tree,VIEW,p -> { p.region(a,RED); p.region(b,GREEN); });
                    page.drawMain();
                    recording.stop();
                    recording.dump(file);
                }
                var operations = RecordingFile.readAllEvents(file).stream()
                        .filter(e -> e.getEventType().getName().equals("com.atomlib.GpuLayer"))
                        .map(e -> e.getString("layer")+" "+e.getString("operation")+" "+e.getString("reason")).toList();
                assertEquals(enabled ? List.of("demo/a reuse unchanged","demo/b unavailable page budget") : List.of(),operations);
            }
        }
    }

    @Test void diagnoseUngroupedRoundingSeparatelyFromTransparentGroupEquality() {
        var grouped = framebuffer(48,24);
        var direct = framebuffer(48,24);
        try (var rt = AtomLibRuntime.open("rounding"); var bridge = new SkijaRenderBridge(rt)) {
            for (var target : List.of(grouped,direct)) {
                bridge.draw(target,c -> {
                    c.clear(BG);
                    var r = new Rect(0,0,12,10);
                    // Original comparison cases: an isolated half-transparent region over
                    // a solid background, and one clipped after a lower region is removed.
                    for (int x : new int[]{0,15}) {
                        int saved = c.save();
                        c.clipRect(io.github.humbleui.types.Rect.makeXYWH(x,2,x==0 ? 7 : 12,10));
                        c.translate(x,2);
                        if (target == grouped) c.saveLayerAlpha(io.github.humbleui.types.Rect.makeWH(12,10),255);
                        ink(c,r,x==0 ? 0x8000ff00 : 0x802277cc);
                        c.restoreToCount(saved);
                    }
                });
            }
            byte[] a = GpuLayerReuseTest.rgba(grouped), b = GpuLayerReuseTest.rgba(direct);
            int max = 0, changed = 0;
            for (int i=0; i<a.length; i++) {
                if (a[i] != b[i]) changed++;
                max = Math.max(max,Math.abs((a[i]&255)-(b[i]&255)));
            }
            System.out.println("Ungrouped vs transparent group, differing channels="+changed+", max difference="+max);
        }
    }
}
