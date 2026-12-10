package com.atom.lib.motion;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

final class MotionGroupTest {
    @Test void retargetsAllValuesOnOneFrameAndMaintainsSpringVelocity() {
        var group = new MotionGroup<>(Map.of(
                "x", MotionGroup.Track.spring(0, 340f, .8f, .01f, .05f),
                "fade", MotionGroup.Track.tween(0)));
        var start = new FrameTime(0, 0, 0);
        var moving = new FrameTime(1, 50_000_000, .05);

        group.target(Map.of("x", 10f, "fade", 1f), start, MotionSpec.STANDARD);
        var middle = group.sample(moving, MotionSpec.STANDARD);
        float speed = group.velocity("x");
        assertTrue(speed > 0);
        assertTrue(middle.get("fade") > 0 && middle.get("fade") < 1);

        group.target(Map.of("x", -4f, "fade", 0f), moving, MotionSpec.STANDARD);
        assertEquals(middle, group.sample(moving, MotionSpec.STANDARD));
        assertEquals(speed, group.velocity("x"));

        assertEquals(Map.of("x", -4f, "fade", 0f), group.sample(moving, MotionSpec.OFF));
        assertTrue(group.complete());
    }

    @Test void tweenOfFiniteOppositeExtremesRemainsFinite() {
        var group = new MotionGroup<>(Map.of("x", MotionGroup.Track.tween(-Float.MAX_VALUE)));
        group.target(Map.of("x", Float.MAX_VALUE), new FrameTime(0, 0, 0), MotionSpec.STANDARD);
        assertEquals(0f, group.sample(new FrameTime(1, 110_000_000, .11), MotionSpec.STANDARD).get("x"));
    }

    @Test void invalidTargetCannotPartlyRetargetAGroup() {
        var group = new MotionGroup<>(Map.of("x", MotionGroup.Track.tween(0), "y", MotionGroup.Track.tween(0)));
        var start = new FrameTime(0, 0, 0);
        assertThrows(IllegalArgumentException.class,
                () -> group.target(Map.of("x", 5f, "y", Float.NaN), start, MotionSpec.OFF));
        assertEquals(Map.of("x", 0f, "y", 0f), group.sample(start, MotionSpec.OFF));
    }
}
