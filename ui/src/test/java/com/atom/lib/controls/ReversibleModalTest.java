package com.atom.lib.controls;

import com.atom.lib.geometry.Viewport;
import com.atom.lib.input.InputResult;
import com.atom.lib.input.KeyEvent;
import com.atom.lib.input.PointerEvent;
import com.atom.lib.layout.NodeId;
import com.atom.lib.layout.PresentationFrame;
import com.atom.lib.motion.FrameTime;
import com.atom.lib.motion.MotionSpec;
import io.github.humbleui.skija.Surface;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

final class ReversibleModalTest {
    @Test void reverseDuringExitKeepsModalOwnershipAndDoesNotReportTheAbandonedClose() {
        try (var f = new ControlFixture()) {
            f.show(480);
            var baseFrame = f.frame;
            var reasons = new ArrayList<ModalCloseReason>();
            var d = dialog(f);
            f.session.openReversible(d, ModalPlacement.RIGHT, reasons::add);
            paint(f, baseFrame, 1, MotionSpec.STANDARD);
            var open = f.frame.box(d.id).border();
            assertEquals(480, open.right());
            assertEquals(0, open.y());
            assertEquals(f.viewport.height(), open.height());

            f.session.closeModal(ModalCloseReason.CANCELLED);
            paint(f, baseFrame, .045, MotionSpec.STANDARD);
            float closingX = f.frame.box(d.id).border().x();
            assertTrue(closingX > open.x());
            assertTrue(reasons.isEmpty());
            assertEquals(InputResult.CONSUMED, f.pointer(PointerEvent.Type.PRESS, 20, 20, 0));
            assertEquals(InputResult.CONSUMED, f.pointer(PointerEvent.Type.RELEASE, 20, 20, 0));

            assertTrue(f.session.reopenModal(d));
            paint(f, baseFrame, .02, MotionSpec.STANDARD);
            assertTrue(f.frame.box(d.id).border().x() < closingX);
            assertTrue(reasons.isEmpty());
            f.session.closeModal(ModalCloseReason.COMPLETED);
            paint(f, baseFrame, 1, MotionSpec.STANDARD);
            assertEquals(List.of(ModalCloseReason.COMPLETED), reasons);
            assertNull(f.session.modalFrame(f.viewport));
            assertFalse(f.session.reopenModal(d));
        }
    }

    @Test void heldInputDoesNotLeakWhenTheSameChildSessionReturns() {
        try (var f = new ControlFixture()) {
            var count = new AtomicInteger();
            var button = new ActionButton(new NodeId("drawer/action"), f.context,
                    new ActionModel("Activate", true, ActionModel.Role.NORMAL), count::incrementAndGet);
            var d = new ModalDialog(new NodeId("drawer"), f.context, new ModalOptions("Settings", 300, 12, true, button.id()));
            d.actions(List.of(button));
            f.show(480);
            var base = f.frame;
            var reasons = new ArrayList<ModalCloseReason>();
            f.session.openReversible(d, ModalPlacement.RIGHT, reasons::add);
            paint(f, base, 1, MotionSpec.STANDARD);
            f.key(KeyEvent.Key.ENTER, true);
            f.session.closeModal(ModalCloseReason.CANCELLED);
            assertTrue(f.session.reopenModal(d));
            f.key(KeyEvent.Key.ENTER, false);
            assertEquals(0, count.get());
            f.key(KeyEvent.Key.ENTER, true);
            f.key(KeyEvent.Key.ENTER, false);
            assertEquals(1, count.get());
            assertTrue(reasons.isEmpty());
        }
    }

    @Test void forcedRemovalReportsOnceAndReleasesDialogBeforeCallback() {
        try (var f = new ControlFixture(); var next = new UiSession(List.of())) {
            var d = dialog(f);
            var reasons = new ArrayList<ModalCloseReason>();
            f.session.openReversible(d, ModalPlacement.CENTER, reason -> {
                reasons.add(reason);
                next.open(d, ignored -> {});
            });
            f.session.cancel(CancelReason.FOCUS_LOST);
            assertEquals(List.of(ModalCloseReason.FOCUS_LOST), reasons);
            assertNull(f.session.modalFrame(new Viewport(480, 360, 1)));
        }
    }

    @Test void movingDrawerPaintsAndHitsItsFooterUntilTheExitCompletes() {
        try (var f = new ControlFixture()) {
            var calls = new AtomicInteger();
            var action = new ActionButton(new NodeId("footer-action"), f.context,
                    new ActionModel("Open", true, ActionModel.Role.NORMAL), calls::incrementAndGet);
            var d = dialog(f);
            d.actions(List.of(action));
            f.show(480);
            var base = f.frame;
            var reasons = new ArrayList<ModalCloseReason>();
            f.session.openReversible(d, ModalPlacement.RIGHT, reasons::add);
            paint(f, base, .065, MotionSpec.STANDARD);
            var moving = f.frame.box(action.id());
            assertTrue(moving.border().right() > f.viewport.width());
            var visible = moving.clip().intersect(moving.hit());
            assertTrue(visible.width() > 0);
            float x = visible.x() + visible.width() / 2;
            float y = visible.y() + visible.height() / 2;
            f.pointer(PointerEvent.Type.PRESS, x, y, 0);
            f.pointer(PointerEvent.Type.RELEASE, x, y, 0);
            assertEquals(1, calls.get());
            f.session.closeModal(ModalCloseReason.COMPLETED);
            paint(f, base, 1, MotionSpec.STANDARD);
            assertEquals(List.of(ModalCloseReason.COMPLETED), reasons);
        }
    }

    @Test void focusLossRejectsReopeningFromAChildCancelCallback() {
        try (var f = new ControlFixture()) {
            var d = dialog(f);
            var reopened = new ArrayList<Boolean>();
            var slider = slider(f, "modal-slider", () -> reopened.add(f.session.reopenModal(d)));
            d.content(slider.node(com.atom.lib.layout.LayoutStyle.column()), List.of(slider));
            f.show(480);
            var base = f.frame;
            var reasons = new ArrayList<ModalCloseReason>();
            f.session.openReversible(d, ModalPlacement.CENTER, reasons::add);
            paint(f, base, 1, MotionSpec.STANDARD);
            var track = f.frame.box(new NodeId("modal-slider/track")).content();
            f.pointer(PointerEvent.Type.PRESS, track.x() + track.width() * .4f, track.y() + track.height() / 2, 0);

            f.session.cancel(CancelReason.FOCUS_LOST);
            assertEquals(List.of(false), reopened);
            assertEquals(List.of(ModalCloseReason.FOCUS_LOST), reasons);
        }
    }

    @Test void callbackCanOpenAConfirmationButOnlyTheDrawnInstanceReceivesInput() {
        try (var f = new ControlFixture()) {
            f.show(480);
            var base = f.frame;
            var confirmation = new ConfirmationDialog(new NodeId("replacement"), f.context,
                    new ConfirmationModel("Title", "Body", "Cancel", "Accept"));
            var results = new ArrayList<ConfirmationResult>();
            f.session.openReversible(dialog(f), ModalPlacement.CENTER, ignored -> f.session.open(confirmation, results::add));
            f.session.closeModal(ModalCloseReason.COMPLETED);
            paint(f, base, 1, MotionSpec.STANDARD);
            f.key(KeyEvent.Key.TAB, true);
            f.key(KeyEvent.Key.TAB, false);
            f.key(KeyEvent.Key.ENTER, true);
            f.key(KeyEvent.Key.ENTER, false);
            assertTrue(results.isEmpty());
            paint(f, base, 1, MotionSpec.STANDARD);
            f.key(KeyEvent.Key.TAB, true);
            f.key(KeyEvent.Key.TAB, false);
            f.key(KeyEvent.Key.ENTER, true);
            f.key(KeyEvent.Key.ENTER, false);
            assertEquals(List.of(ConfirmationResult.CONFIRMED), results);
        }
    }

    @Test void openingReservesTheSlotBeforeItCancelsBaseControls() {
        try (var f = new ControlFixture(); var other = new UiSession(List.of())) {
            var nested = new ModalDialog(new NodeId("nested"), f.context, new ModalOptions("Inner", 100, 4, true, null));
            var accepted = new AtomicInteger();
            var slider = slider(f, "width", () -> {
                try {
                    f.session.open(nested, ignored -> {});
                    accepted.incrementAndGet();
                } catch (IllegalStateException reserved) {
                    // The outer open already owns the modal slot.
                }
            });
            f.slider = slider;
            f.session.setControls(List.of(slider));
            f.show(480);
            f.press();
            f.session.openReversible(dialog(f), ModalPlacement.CENTER, ignored -> {});
            assertEquals(0, accepted.get());
            assertDoesNotThrow(() -> other.open(nested, ignored -> {}));
        }
    }

    @Test void heldKeyFromBeforeFirstPaintStaysSuppressedThroughRelease() {
        try (var f = new ControlFixture()) {
            var calls = new AtomicInteger();
            var button = new ActionButton(new NodeId("default"), f.context,
                    new ActionModel("Open", true, ActionModel.Role.NORMAL), calls::incrementAndGet);
            var d = new ModalDialog(new NodeId("drawer"), f.context, new ModalOptions("Settings", 300, 12, true, button.id()));
            d.actions(List.of(button));
            f.show(480);
            var base = f.frame;
            f.session.openReversible(d, ModalPlacement.CENTER, ignored -> {});
            f.key(KeyEvent.Key.ENTER, true);
            paint(f, base, 1, MotionSpec.STANDARD);
            f.key(KeyEvent.Key.ENTER, true);
            f.key(KeyEvent.Key.ENTER, false);
            assertEquals(0, calls.get());
            f.key(KeyEvent.Key.ENTER, true);
            f.key(KeyEvent.Key.ENTER, false);
            assertEquals(1, calls.get());
        }
    }

    @Test void rightFooterFocusWaitsForItsButtonAndSurvivesAReversedExit() {
        try (var f = new ControlFixture()) {
            var labels = new ArrayList<String>();
            var left = new ActionButton(new NodeId("left"), f.context,
                    new ActionModel("Left", true, ActionModel.Role.NORMAL), () -> labels.add("left"));
            var right = new ActionButton(new NodeId("right"), f.context,
                    new ActionModel("Right", true, ActionModel.Role.NORMAL), () -> labels.add("right"));
            var d = new ModalDialog(new NodeId("drawer"), f.context, new ModalOptions("Settings", 300, 12, true, right.id()));
            d.actions(List.of(left, right));
            f.show(480);
            var base = f.frame;
            f.session.openReversible(d, ModalPlacement.RIGHT, ignored -> {});
            paint(f, base, .045, MotionSpec.STANDARD);
            assertTrue(f.frame.box(left.id()).hit().intersect(f.frame.box(left.id()).clip()).width() > 0);
            assertEquals(0, f.frame.box(right.id()).hit().intersect(f.frame.box(right.id()).clip()).width());
            paint(f, base, 1, MotionSpec.STANDARD);
            f.key(KeyEvent.Key.ENTER, true);
            f.key(KeyEvent.Key.ENTER, false);

            f.session.closeModal(ModalCloseReason.CANCELLED);
            paint(f, base, .09, MotionSpec.STANDARD);
            assertTrue(f.session.reopenModal(d));
            paint(f, base, 1, MotionSpec.STANDARD);
            f.key(KeyEvent.Key.ENTER, true);
            f.key(KeyEvent.Key.ENTER, false);
            assertEquals(List.of("right", "right"), labels);
        }
    }

    @Test void openingReservesDialogOwnershipAcrossSessions() {
        try (var f = new ControlFixture(); var other = new UiSession(List.of())) {
            var d = dialog(f);
            var accepted = new AtomicInteger();
            var slider = slider(f, "width", () -> {
                try {
                    other.open(d, ignored -> {});
                    accepted.incrementAndGet();
                } catch (IllegalArgumentException owned) {
                    // An opening dialog is already reserved by its owner.
                }
            });
            f.slider = slider;
            f.session.setControls(List.of(slider));
            f.show(480);
            f.press();
            f.session.openReversible(d, ModalPlacement.CENTER, ignored -> {});
            assertEquals(0, accepted.get());
            assertNull(other.modalFrame(f.viewport));
        }
    }

    @Test void reentrantCloseKeepsTheNewReasonOnCancelFailure() {
        try (var f = new ControlFixture()) {
            var d = dialog(f);
            var slider = slider(f, "modal-slider", () -> {
                assertTrue(f.session.reopenModal(d));
                f.session.closeModal(ModalCloseReason.COMPLETED);
                throw new IllegalStateException("cancel callback failed");
            });
            d.content(slider.node(com.atom.lib.layout.LayoutStyle.column()), List.of(slider));
            f.show(480);
            var base = f.frame;
            var reasons = new ArrayList<ModalCloseReason>();
            f.session.openReversible(d, ModalPlacement.CENTER, reasons::add);
            paint(f, base, 1, MotionSpec.STANDARD);
            var track = f.frame.box(new NodeId("modal-slider/track")).content();
            f.pointer(PointerEvent.Type.PRESS, track.x() + track.width() * .4f, track.y() + track.height() / 2, 0);

            assertThrows(IllegalStateException.class, () -> f.session.closeModal(ModalCloseReason.CANCELLED));
            assertEquals(List.of(ModalCloseReason.COMPLETED), reasons);
        }
    }

    private static Slider slider(ControlFixture f, String id, Runnable cancelled) {
        return new Slider(new NodeId(id), f.context, f.model(480), value -> "" + value, new SliderEvents() {
            @Override public void preview(float value) {}
            @Override public void commit(float before, float value) {}
            @Override public void cancel(float value, CancelReason reason) { cancelled.run(); }
        });
    }

    private static ModalDialog dialog(ControlFixture f) {
        return new ModalDialog(new NodeId("drawer"), f.context, new ModalOptions("Settings", 300, 12, true, null));
    }

    private static void paint(ControlFixture f, PresentationFrame base, double delta, MotionSpec spec) {
        var time = new FrameTime(++f.ticks, f.ticks * 16_000_000, delta);
        var modal = f.session.modalFrame(f.viewport, time, spec.enabled());
        f.frame = modal == null ? base : PresentationFrame.compose(List.of(base, modal));
        try (var surface = Surface.makeRasterN32Premul((int) f.viewport.width(), (int) f.viewport.height())) {
            f.session.paint(surface.getCanvas(), f.frame, f.viewport, time, spec.enabled());
        }
    }
}
