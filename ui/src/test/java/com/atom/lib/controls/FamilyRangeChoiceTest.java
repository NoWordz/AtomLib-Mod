// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.controls;

import com.atom.lib.design.*;
import com.atom.lib.design.atomchat.AtomChatFonts;
import com.atom.lib.design.material.SurfaceStyle;
import com.atom.lib.geometry.Rect;
import com.atom.lib.geometry.Viewport;
import com.atom.lib.input.KeyEvent;
import com.atom.lib.input.PointerEvent;
import com.atom.lib.layout.*;
import com.atom.lib.motion.FrameTime;
import io.github.humbleui.skija.EncoderPNG;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Surface;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.*;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import static com.atom.lib.input.PointerEvent.Type.*;
import static org.junit.jupiter.api.Assertions.*;

class FamilyRangeChoiceTest {
    private static final NodeId RANGE = new NodeId("level"), CHOICE = new NodeId("mode");
    private static final Viewport VIEW = new Viewport(300, 200, 1);
    private static final int ACCENT = 0xff196936, OTHER = 0xff973661, BASE = 0xffdddddd;
    private static final int RAIL = 0xff343943, THUMB = 0xfffba621;

    private static DesignSystem design(int accent, int diameter, int gap) {
        var row = new ControlFamily("base", "on", "ink", "accent", AtomChatFonts.BODY,
                14, 40, Edges.uniform(6), 4, "move");
        var family = new UiFamily("paper", new ResponsiveLayout(LayoutStyle.column().spacing(8, 10)),
                Map.of(), Map.of(), Map.of("amount", new ControlFamily.Slider(row, diameter/4f, diameter, "rail", "knob")),
                Map.of("mode", new ControlFamily.Segments(row, gap)));
        return new DesignSystem(Map.of("ink", 0xff111111, "accent", accent, "rail", RAIL, "knob", THUMB),
                Map.of("paper", SurfaceStyle.solid(-1, 0), "base", SurfaceStyle.solid(BASE, 3),
                        "on", SurfaceStyle.solid(accent, 3)),
                Map.of("move", MotionFamily.standard()), Map.of("prefs", family));
    }

    private static ChoiceModel model(String selected) {
        return new ChoiceModel(List.of(new ChoiceModel.Option("a", "A", true),
                new ChoiceModel.Option("b", "B", false), new ChoiceModel.Option("c", "C", true)), selected);
    }

    private static final class Page implements SliderEvents {
        final Slider slider;
        final SegmentedChoice choice;
        final List<Float> previews = new ArrayList<>(), commits = new ArrayList<>();
        final List<CancelReason> cancelled = new ArrayList<>();
        final List<String> choices = new ArrayList<>();

        Page(AppearanceSession ui, HostDesign design) {
            ui.design(design);
            slider = ui.slider("prefs", "amount", RANGE, new SliderModel("Volume", "Music", 25, 0, 100, 5, true),
                    v -> Math.round(v) + "%", this);
            choice = ui.segmentedChoice("prefs", "mode", CHOICE, model("a"), choices::add);
            var controls = new ArrayList<Control>();
            controls.add(slider);
            controls.addAll(choice.controls());
            ui.input().setControls(controls);
        }
        @Override public void preview(float value) { previews.add(value); }
        @Override public void commit(float initial, float value) { commits.add(value); }
        @Override public void cancel(float value, CancelReason reason) { cancelled.add(reason); }
    }

    private record Result(PresentationFrame geometry, BufferedImage image) {
        Rect track() { return geometry.box(new NodeId("level/track")).content(); }
        Rect button(String id) { return geometry.box(new NodeId("mode/" + id)).border(); }
        int pixel(float x, float y) { return image.getRGB((int)x, (int)y); }
        int surface(String option) {
            var r = button(option);
            return pixel(r.x() + 6, r.y() + 6);
        }
    }

    private static Result draw(AppearanceSession ui, ControlFixture f, long tick) throws IOException {
        try (var frame = ui.beginFrame(new FrameTime(tick, tick * 16_000_000, .016), VIEW);
             var surface = Surface.makeRaster(ImageInfo.makeN32Premul(300, 200))) {
            var geometry = frame.render(surface.getCanvas(), "prefs", new NodeId("root"), f.engine);
            try (var image = surface.makeImageSnapshot(); var data = EncoderPNG.encode(image)) {
                return new Result(geometry, ImageIO.read(new ByteArrayInputStream(data.getBytes())));
            }
        }
    }

    private static void pointer(AppearanceSession ui, PointerEvent.Type type, float x, float y) {
        ui.input().pointer(new PointerEvent(type, x, y, 0));
    }

    private static void click(AppearanceSession ui, Rect r) {
        float x = r.x() + r.width()/2, y = r.y() + r.height()/2;
        pointer(ui, PRESS, x, y);
        pointer(ui, RELEASE, x, y);
    }

    private static void key(AppearanceSession ui, KeyEvent.Key key) {
        ui.input().key(new KeyEvent(key, true, false, false, false));
        ui.input().key(new KeyEvent(key, false, false, false, false));
    }

    @Test void separateHostsSampleTheirOwnPixelsAndDimensionsOnlyOnANewFrame() throws IOException {
        try (var f = new ControlFixture(); var a = new AppearanceSession(f.text); var b = new AppearanceSession(f.text)) {
            var host = new HostDesign(design(ACCENT, 16, 4));
            var page = new Page(a, host);
            new Page(b, new HostDesign(design(OTHER, 24, 10)));
            Result left = draw(a, f, 0), right = draw(b, f, 0);
            var track = left.track();
            float y = track.y() + track.height()/2;
            assertEquals(4, track.height());
            assertEquals(ACCENT, left.pixel(track.x() + 10, y));
            assertEquals(THUMB, left.pixel(track.x() + track.width()/4, y));
            assertEquals(RAIL, left.pixel(track.right() - 8, y));
            assertEquals(ACCENT, left.surface("a"));
            assertEquals(OTHER, right.surface("a"));
            assertEquals(BASE, left.surface("c"));
            assertEquals(4, left.button("b").x() - left.button("a").right(), .01);
            assertEquals(left.button("a").y(), left.button("c").y());
            host.publish(design(0xff0000ff, 32, 16));
            assertEquals(left.track(), draw(a, f, 0).track());
            Result next = draw(a, f, 1);
            assertEquals(8, next.track().height());
            assertEquals(track.width()-16, next.track().width(), .01);
            assertEquals(16, next.button("b").x() - next.button("a").right(), .01);
            assertEquals(0xff0000ff, next.surface("a"));
            assertEquals(0xff0000ff, next.pixel(next.track().x()+10, next.track().y()+4));
            assertEquals(right.track(), draw(b, f, 1).track());
            a.input().setControls(List.of());
            assertThrows(IllegalArgumentException.class, () -> b.input().setControls(List.of(page.slider)));
            assertThrows(IllegalArgumentException.class, () -> b.input().setControls(page.choice.controls()));
        }
    }

    @Test void resizeDuringDragUsesDisplayedTravelAndCancelDoesNotCommit() throws IOException {
        try (var f = new ControlFixture(); var ui = new AppearanceSession(f.text)) {
            var host = new HostDesign(design(ACCENT, 16, 4));
            var page = new Page(ui, host);
            var track = draw(ui, f, 0).track();
            float x = track.x()+track.width()/4, y = track.y()+track.height()/2;
            pointer(ui, PRESS, x, y);
            assertTrue(page.previews.isEmpty());
            pointer(ui, MOVE, x+12, y);
            float before = page.slider.previewValue();
            assertEquals(25+1200/track.width(), before, .001);
            host.publish(design(OTHER, 32, 8));
            var changed = draw(ui, f, 1).track();
            pointer(ui, MOVE, x+12, y);
            assertEquals(before, page.slider.previewValue());
            pointer(ui, MOVE, x+22, y);
            assertEquals(before+1000/changed.width(), page.slider.previewValue(), .001);
            key(ui, KeyEvent.Key.ESCAPE);
            pointer(ui, RELEASE, x+22, y);
            assertEquals(25, page.slider.previewValue());
            assertEquals(List.of(CancelReason.ESCAPE), page.cancelled);
            assertTrue(page.commits.isEmpty());
            pointer(ui, PRESS, changed.right(), changed.y()+1);
            pointer(ui, RELEASE, changed.right(), changed.y()+1);
            key(ui, KeyEvent.Key.LEFT);
            assertEquals(List.of(100f, 95f), page.commits);
        }
    }

    @Test void segmentsUseOneRowWithRealSelectionDisabledFocusAndCancellation() throws IOException {
        try (var f = new ControlFixture(); var ui = new AppearanceSession(f.text)) {
            var page = new Page(ui, new HostDesign(design(ACCENT, 16, 4)));
            var first = draw(ui, f, 0);
            click(ui, first.button("b"));
            click(ui, first.button("a"));
            assertTrue(page.choices.isEmpty());
            key(ui, KeyEvent.Key.TAB);
            key(ui, KeyEvent.Key.SPACE);
            assertEquals(List.of("c"), page.choices);
            page.choice.update(model("c"));
            var next = draw(ui, f, 1);
            assertEquals(ACCENT, next.surface("c"));
            assertEquals(BASE, next.surface("a"));
            var a = next.button("a");
            pointer(ui, PRESS, a.x()+10, a.y()+10);
            pointer(ui, RELEASE, next.button("c").x()+10, a.y()+10);
            assertEquals(List.of("c"), page.choices);
            click(ui, a);
            assertEquals(List.of("c","a"), page.choices);
        }
    }

    @Test void manualGroupWithNoThumbTravelDoesNotPaintOrAcceptAnInvisibleTrack() throws IOException {
        try (var f = new ControlFixture(); var ui = new AppearanceSession(f.text);
             var surface = Surface.makeRaster(ImageInfo.makeN32Premul(300, 200))) {
            var page = new Page(ui, new HostDesign(design(ACCENT, 32, 4)));
            try (var frame = ui.beginFrame(new FrameTime(1, 0, 0), VIEW)) {
                var narrow = LayoutStyle.column().size(Length.points(36), Length.auto());
                var tree = new LayoutTree(frame.group("prefs", new NodeId("page"), List.of(
                        page.slider.node(narrow), page.choice.node(LayoutStyle.row()))));
                var geometry = PresentationFrame.create(tree, f.engine.layout(tree, VIEW), VIEW,
                        Map.of(), new PresentationFrame.Offset(0, 0));
                surface.getCanvas().clear(0xffffffff);
                frame.paint(surface.getCanvas(), geometry);
                var track = geometry.box(new NodeId("level/track"));
                assertEquals(0, track.content().width());
                click(ui, track.hit());
                assertTrue(page.previews.isEmpty());
                assertTrue(page.commits.isEmpty());
                var box = geometry.box(RANGE).border();
                try (var image = surface.makeImageSnapshot(); var data = EncoderPNG.encode(image)) {
                    var pixels = ImageIO.read(new ByteArrayInputStream(data.getBytes()));
                    int y = (int)(track.border().y()+16);
                    assertEquals(BASE, pixels.getRGB((int)(box.x()+12), y));
                    assertEquals(0xffffffff, pixels.getRGB((int)box.right()+1, y));
                }
                click(ui, geometry.box(new NodeId("mode/c")).border());
                assertEquals(List.of("c"), page.choices);
            }
        }
    }

    @Test void missingRolesAndInvalidDimensionsFailBeforePublication() {
        var current = design(ACCENT, 16, 4);
        var host = new HostDesign(current);
        var colors = new HashMap<>(current.colors());
        colors.remove("knob");
        assertThrows(IllegalArgumentException.class, () -> host.publish(
                new DesignSystem(colors, current.surfaces(), current.motions(), current.families())));
        assertSame(current, host.snapshot().system());
        var family = current.family("prefs");
        var row = family.slider("amount").row();
        assertThrows(IllegalArgumentException.class, () -> new ControlFamily.Slider(row, 20, 15, "rail", "knob"));
        assertThrows(IllegalArgumentException.class, () -> new ControlFamily.Segments(row, Float.NaN));
        assertThrows(IllegalArgumentException.class, () -> family.segments("absent"));
        assertThrows(UnsupportedOperationException.class, () -> family.sliders().clear());
    }
}
