// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.motion;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class CubicBezierTest {
    @Test void cssTimeIsNotTheCurveParameter() {
        var ease = new CubicBezier(.25, .1, .25, 1);
        assertEquals(.802403387584857, ease.at(.5), 1e-12);
        assertEquals(5.21507, 16 * new CubicBezier(.23, 1, .32, 1).at(.08), 1e-5);
        // At parameter 1/2, x = (3*x1 + 3*x2 + 1)/8 and y = (3*y1 + 3*y2 + 1)/8.
        assertEquals(.77, new CubicBezier(.32, .72, 0, 1).at(.245), 1e-12);
        assertEquals(0, ease.at(-1));
        assertEquals(1, ease.at(2));
    }

    @Test void flatTimeDerivativesAndReversedControlsStayAccurate() {
        var interior = new CubicBezier(1, 1.0 / 3, 0, 2.0 / 3);
        assertEquals(.5, interior.at(.5), 1e-14);
        assertEquals(.501, interior.at(.500000004), 1e-10);
        assertEquals(.25, new CubicBezier(0, 1.0 / 3, 0, 2.0 / 3).at(1.0 / 64), 1e-14);
        assertEquals(.75, new CubicBezier(1, 1.0 / 3, 1, 2.0 / 3).at(63.0 / 64), 1e-14);
        assertEquals(.3, new CubicBezier(.91, .91, .07, .07).at(.3));
    }

    @Test void timelinePreservesOvershootOnReversalSeekAndReducedMotion() {
        var curve = new CubicBezier(.25, 2, .75, 2);
        var track = MotionTimeline.<String>builder().label("intro", .1)
                .at("x", "intro", 0, 1, 10, 30, curve)
                .then("x", 1, 30, 10, curve).build();
        assertEquals(42.5f, track.sample(.6).get("x"));
        assertEquals(-2.5f, track.sample(1.6).get("x"));
        var player = track.player();
        player.seek(.6, new FrameTime(1, 0, 0));
        player.reverse(new FrameTime(1, 0, 0), true);
        assertEquals(42.5f, player.sample(new FrameTime(1, 0, 0), true).get("x"));
        assertEquals(track.sample(.35), player.sample(new FrameTime(2, 250_000_000, .25), true));
        assertEquals(10f, player.sample(new FrameTime(3, 260_000_000, .01), false).get("x"));
        assertFalse(player.running());
        player.play(new FrameTime(4, 280_000_000, .02), false);
        assertEquals(track.duration(), player.seconds());
        assertFalse(player.running());
    }

    @Test void rejectsBadInputsAndStillAcceptsTheOriginalEnumOverload() {
        assertThrows(IllegalArgumentException.class, () -> new CubicBezier(-.01, 0, 1, 1));
        assertThrows(IllegalArgumentException.class, () -> new CubicBezier(0, 0, 1.01, 1));
        assertThrows(IllegalArgumentException.class, () -> new CubicBezier(0, Double.NaN, 1, 1));
        var curve = new CubicBezier(.25, -2, .75, -2);
        assertEquals(-1.375, curve.at(.5));
        assertThrows(IllegalArgumentException.class, () -> curve.at(Double.POSITIVE_INFINITY));
        assertThrows(NullPointerException.class, () -> MotionTimeline.builder().at("x", 0, 1, 0, 1, null));
        var t = MotionTimeline.builder().at("x", 0, 1, 0, 1, MotionTimeline.Easing.CUBIC_OUT).build();
        assertEquals(.875f, t.sample(.5).get("x"));
    }
}
