package com.atom.lib.motion;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

final class MotionTimelineTest {
    private final MotionTimeline<String> timeline = MotionTimeline.<String>builder()
            .label("intro", 0)
            .at("x", "intro", 0, 2, 0, 20)
            .at("alpha", "intro", .5, 1, 0, 1)
            .then("alpha", 1, 1, 0)
            .build();

    @Test void overlapsTracksAndAppendsAfterTheWholeCurrentTimeline() {
        var sample = timeline.sample(1);
        assertEquals(10, sample.get("x"), 1e-5f);
        assertEquals(.5f, sample.get("alpha"), 1e-5f);
        assertEquals(1, timeline.sample(2).get("alpha"));
        assertEquals(.5f, timeline.sample(2.5).get("alpha"), 1e-5f);
    }

    @Test void reversingKeepsPlayheadAndDoesNotAdvanceOnTheSameFrame() {
        var player = timeline.player();
        player.play(frame(0), true);
        assertEquals(timeline.sample(1), player.sample(frame(1000), true));
        player.reverse(frame(1000), true);
        assertEquals(timeline.sample(1), player.sample(frame(1000), true));
        assertEquals(timeline.sample(.5), player.sample(frame(1500), true));
        player.pause(frame(1500), true);
        assertEquals(timeline.sample(.5), player.sample(frame(1900), true));
        player.seek(2, frame(1900));
        assertEquals(timeline.sample(2), player.sample(frame(2000), true));
        player.play(frame(2000), false);
        assertEquals(timeline.sample(3), player.sample(frame(2000), false));
    }

    @Test void rejectsOverlappingWritersForOneTrack() {
        assertThrows(IllegalArgumentException.class, () -> MotionTimeline.<String>builder()
                .at("x", 0, 2, 0, 10)
                .at("x", 1, 2, 10, 20)
                .build());
    }

    @Test void completionIsIndependentOfSamplingFrequency() {
        var oneSecond = MotionTimeline.<String>builder().at("x", 0, 1, 0, 1).build();
        var player = oneSecond.player();
        player.play(frame(0), true);
        for (int ms = 100; ms <= 1000; ms += 100) player.sample(frame(ms), true);
        assertEquals(1d, player.seconds());
        assertFalse(player.running());
    }

    @Test void playbackFromNonzeroAnchorSettlesAtTheClockBoundary() {
        var timeline = MotionTimeline.<String>builder().at("x", 0, .8, 0, 1).build();
        var player = timeline.player();
        player.seek(.7, frame(0));
        player.play(frame(0), true);
        assertEquals(1f, player.sample(frame(100), true).get("x"));
        assertEquals(.8, player.seconds());
        assertFalse(player.running());
    }

    private static FrameTime frame(long milliseconds) {
        return new FrameTime(milliseconds, milliseconds * 1_000_000L, .001);
    }
}
