package com.atom.lib.layout;

import com.atom.lib.geometry.Viewport;
import com.atom.lib.layout.internal.YogaLayoutEngine;
import com.atom.lib.motion.MotionTimeline;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.types.Rect;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

final class AnimatedLayoutStyleTest {
    @Test void sampledConstraintReflowsPeersAndUpdatesThePresentedHitBox() {
        var expanding = LayoutNode.leaf("wide", LayoutStyle.column().size(Length.points(30), Length.points(20)), null, 0);
        var peer = LayoutNode.leaf("peer", LayoutStyle.column().size(Length.points(40), Length.points(20)), null, 0);
        var root = new LayoutNode(new NodeId("root"), LayoutStyle.row().size(Length.points(200), Length.points(30)),
                List.of(expanding, peer), null, 0);
        var authored = new LayoutTree(root);
        var timeline = MotionTimeline.<NodeId>builder().at(expanding.id(), 0, 1, 30, 90).build();
        var viewport = new Viewport(200, 100, 1);

        try (var engine = new YogaLayoutEngine()) {
            var sampled = timeline.sample(.5);
            var animated = authored.withStyles(Map.of(expanding.id(),
                    expanding.style().size(Length.points(sampled.get(expanding.id())), Length.points(20))));
            var frame = PresentationFrame.create(animated, engine.layout(animated, viewport), viewport,
                    Map.of(), new PresentationFrame.Offset(0, 0));

            assertEquals(60, frame.box(peer.id()).border().x());
            assertEquals(peer.id(), frame.topAt(Set.of(peer.id()), 70, 10));
            assertNull(frame.topAt(Set.of(peer.id()), 35, 10));
            try (var surface = Surface.makeRasterN32Premul(200, 100);
                 var paint = new Paint().setColor(0xffec6603);
                 var bitmap = new Bitmap()) {
                var box = frame.forPainting(peer.id()).box(peer.id()).border();
                surface.getCanvas().clear(0xff000000);
                surface.getCanvas().drawRect(Rect.makeXYWH(box.x(), box.y(), box.width(), box.height()), paint);
                try (var image = surface.makeImageSnapshot()) {
                    bitmap.allocN32Pixels(200, 100);
                    assertTrue(image.readPixels(bitmap));
                    assertEquals(0xffec6603, bitmap.getColor(70, 10));
                    assertEquals(0xff000000, bitmap.getColor(35, 10));
                }
            }
            assertEquals(Length.points(30), authored.node(expanding.id()).style().width());
            assertSame(peer, animated.node(peer.id()));
        }
    }

    @Test void rejectsAnIdThatDoesNotBelongToTheAuthoredTree() {
        var tree = new LayoutTree(LayoutNode.leaf("root", LayoutStyle.column(), null, 0));
        assertThrows(IllegalArgumentException.class,
                () -> tree.withStyles(Map.of(new NodeId("missing"), LayoutStyle.row())));
    }
}
