// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.motion;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/** Immutable scalar tracks on one clock. All times are in seconds. */
public final class MotionTimeline<K> {
    /** Immutable timing functions. Segment times are normalized before sampling. */
    public sealed interface Curve permits Easing, CubicBezier {
        double at(double t);
    }

    public enum Easing implements Curve {
        LINEAR, SMOOTHSTEP, CUBIC_OUT;

        @Override public double at(double t) {
            return switch (this) {
                case LINEAR -> t;
                case SMOOTHSTEP -> t * t * (3 - 2 * t);
                case CUBIC_OUT -> 1 - (1 - t) * (1 - t) * (1 - t);
            };
        }
    }

    private record Segment(double start, double end, float from, float to, Curve easing) {
        float at(double seconds) {
            if (seconds <= start) return from;
            if (seconds >= end) return to;
            double t = easing.at((seconds - start) / (end - start));
            return (float) (from + ((double) to - from) * t);
        }
    }

    private final Map<K, List<Segment>> tracks;
    private final Map<String, Double> labels;
    private final double duration;

    private MotionTimeline(Map<K, List<Segment>> tracks, Map<String, Double> labels, double duration) {
        this.tracks = Map.copyOf(tracks);
        this.labels = Map.copyOf(labels);
        this.duration = duration;
    }

    public static <K> Builder<K> builder() {
        return new Builder<>();
    }

    public double duration() {
        return duration;
    }

    public double label(String name) {
        return labelTime(labels, name);
    }

    /** Before its first segment a track holds the first start value; in gaps it holds the last end value. */
    public Map<K, Float> sample(double seconds) {
        if (!Double.isFinite(seconds)) throw new IllegalArgumentException("Invalid playhead");
        var values = new LinkedHashMap<K, Float>();
        for (var entry : tracks.entrySet()) {
            var track = entry.getValue();
            int low = 0;
            int high = track.size() - 1;
            while (low < high) {
                int next = low + (high - low + 1) / 2;
                if (track.get(next).start <= seconds) low = next;
                else high = next - 1;
            }
            values.put(entry.getKey(), track.get(low).at(seconds));
        }
        return Map.copyOf(values);
    }

    public Player<K> player() {
        return new Player<>(this);
    }

    private static double labelTime(Map<String, Double> labels, String name) {
        Double time = labels.get(name);
        if (time == null) throw new IllegalArgumentException("Unknown timeline label: " + name);
        return time;
    }

    public static final class Builder<K> {
        private final Map<K, List<Segment>> tracks = new LinkedHashMap<>();
        private final Map<String, Double> labels = new LinkedHashMap<>();
        private double duration;

        private Builder() {}

        public Builder<K> label(String name, double seconds) {
            Objects.requireNonNull(name);
            if (name.isBlank() || !Double.isFinite(seconds) || seconds < 0
                    || labels.putIfAbsent(name, seconds) != null) {
                throw new IllegalArgumentException("Invalid or duplicate timeline label: " + name);
            }
            duration = Math.max(duration, seconds);
            return this;
        }

        public Builder<K> at(K key, double start, double length, float from, float to) {
            return at(key, start, length, from, to, Easing.SMOOTHSTEP);
        }

        public Builder<K> at(K key, double start, double length, float from, float to, Easing easing) {
            return at(key, start, length, from, to, (Curve) easing);
        }

        public Builder<K> at(K key, double start, double length, float from, float to, Curve easing) {
            Objects.requireNonNull(key);
            Objects.requireNonNull(easing);
            double end = start + length;
            if (start < 0 || !Double.isFinite(end) || end <= start || !Float.isFinite(from) || !Float.isFinite(to)) {
                throw new IllegalArgumentException("Invalid timeline segment");
            }
            tracks.computeIfAbsent(key, ignored -> new ArrayList<>()).add(new Segment(start, end, from, to, easing));
            duration = Math.max(duration, end);
            return this;
        }

        public Builder<K> at(K key, String label, double offset, double length, float from, float to) {
            return at(key, labelTime(labels, label) + offset, length, from, to);
        }

        public Builder<K> then(K key, double length, float from, float to) {
            return at(key, duration, length, from, to);
        }

        public Builder<K> at(K key, String label, double offset, double length, float from, float to, Curve easing) {
            return at(key, labelTime(labels, label) + offset, length, from, to, easing);
        }

        public Builder<K> then(K key, double length, float from, float to, Curve easing) {
            return at(key, duration, length, from, to, easing);
        }

        public MotionTimeline<K> build() {
            var sorted = new LinkedHashMap<K, List<Segment>>();
            for (var entry : tracks.entrySet()) {
                var segments = entry.getValue().stream().sorted(Comparator.comparingDouble(Segment::start)).toList();
                double end = 0;
                for (var segment : segments) {
                    if (segment.start < end) throw new IllegalArgumentException("Overlapping timeline track: " + entry.getKey());
                    end = segment.end;
                }
                sorted.put(entry.getKey(), segments);
            }
            return new MotionTimeline<>(sorted, labels, duration);
        }
    }

    /** Per-owner playback state. Direction changes retain the sampled time. */
    public static final class Player<K> {
        private final MotionTimeline<K> timeline;
        private double seconds;
        private long lastFrame;
        private long lastNow;
        private long originNanos;
        private double originSeconds;
        private boolean sampled;
        private int direction;

        private Player(MotionTimeline<K> timeline) {
            this.timeline = timeline;
        }

        public double seconds() {
            return seconds;
        }

        public boolean running() {
            return direction != 0;
        }

        public void play(FrameTime time, boolean enabled) {
            move(1, time, enabled);
        }

        public void reverse(FrameTime time, boolean enabled) {
            move(-1, time, enabled);
        }

        private void move(int next, FrameTime time, boolean enabled) {
            advance(time, enabled);
            direction = next;
            anchor();
            settle(enabled);
        }

        public void pause(FrameTime time, boolean enabled) {
            advance(time, enabled);
            direction = 0;
        }

        public void seek(double seconds, FrameTime time) {
            if (!Double.isFinite(seconds) || seconds < 0 || seconds > timeline.duration) {
                throw new IllegalArgumentException("Seek outside timeline");
            }
            advance(time, true);
            this.seconds = seconds;
            anchor();
            settle(true);
        }

        public void seek(String label, FrameTime time) {
            seek(timeline.label(label), time);
        }

        public Map<K, Float> sample(FrameTime time, boolean enabled) {
            advance(time, enabled);
            return timeline.sample(seconds);
        }

        private void advance(FrameTime time, boolean enabled) {
            Objects.requireNonNull(time);
            if (sampled && (time.frameId() < lastFrame || time.nowNanos() < lastNow
                    || time.frameId() == lastFrame && time.nowNanos() != lastNow)) {
                throw new IllegalArgumentException("Nonmonotonic timeline frame");
            }
            if (sampled && time.frameId() != lastFrame && enabled && direction != 0) {
                long elapsed = time.nowNanos() - originNanos;
                double nanos = elapsed >= 0 ? elapsed : (double) time.nowNanos() - originNanos;
                double end = direction > 0 ? timeline.duration : 0;
                // Compare in the clock's units so a fractional seek does not strand the playhead
                // a floating-point rounding step away from its endpoint.
                double remainingNanos = Math.rint(Math.abs(end - originSeconds) * 1e9);
                seconds = nanos >= remainingNanos ? end : originSeconds + direction * (nanos / 1e9);
            }
            sampled = true;
            lastFrame = time.frameId();
            lastNow = time.nowNanos();
            settle(enabled);
        }

        private void anchor() {
            originNanos = lastNow;
            originSeconds = seconds;
        }

        private void settle(boolean enabled) {
            if (direction > 0 && (!enabled || seconds >= timeline.duration)) {
                seconds = timeline.duration;
                direction = 0;
            } else if (direction < 0 && (!enabled || seconds <= 0)) {
                seconds = 0;
                direction = 0;
            }
        }
    }
}
