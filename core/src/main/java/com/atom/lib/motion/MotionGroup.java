// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.motion;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Retargets a fixed set of properties together. Each property keeps its own tween or spring state. */
public final class MotionGroup<K> {
    public record Track(float initial, Spring spring) {
        public Track {
            if (!Float.isFinite(initial)) throw new IllegalArgumentException("Invalid initial value");
        }

        public static Track tween(float initial) {
            return new Track(initial, null);
        }

        public static Track spring(float initial, float stiffness, float damping, float positionTolerance,
                                   float velocityTolerance) {
            return new Track(initial, new Spring(stiffness, damping, positionTolerance, velocityTolerance));
        }
    }

    public record Spring(float stiffness, float dampingRatio, float positionTolerance, float velocityTolerance) {
        public Spring {
            if (!Float.isFinite(stiffness) || stiffness <= 0 || !Float.isFinite(dampingRatio) || dampingRatio < 0
                    || !Float.isFinite(positionTolerance) || positionTolerance <= 0
                    || !Float.isFinite(velocityTolerance) || velocityTolerance <= 0) {
                throw new IllegalArgumentException("Invalid spring parameters");
            }
        }
    }

    private interface Driver {
        void target(float value, FrameTime time, MotionSpec spec);
        float sample(FrameTime time, MotionSpec spec);
        boolean complete();
    }

    private record TweenDriver(Transition tween) implements Driver {
        @Override public void target(float value, FrameTime time, MotionSpec spec) {
            tween.target(value, time, spec.transitionSeconds(), spec.enabled());
        }
        @Override public float sample(FrameTime time, MotionSpec spec) {
            return tween.sample(time, spec.enabled());
        }
        @Override public boolean complete() {
            return tween.complete();
        }
    }

    private record SpringDriver(SpringAnim spring) implements Driver {
        @Override public void target(float value, FrameTime time, MotionSpec spec) {
            spring.update(time, spec.enabled());
            spring.setTarget(value);
            if (!spec.enabled()) spring.snapTo(value);
        }
        @Override public float sample(FrameTime time, MotionSpec spec) {
            spring.update(time, spec.enabled());
            return spring.value();
        }
        @Override public boolean complete() {
            return spring.isSettled();
        }
    }

    private final Map<K, Driver> drivers;
    private FrameTime current;

    public MotionGroup(Map<K, Track> tracks) {
        var entries = new LinkedHashMap<K, Driver>();
        Map.copyOf(tracks).forEach((key, track) -> entries.put(key, driver(track)));
        drivers = Map.copyOf(entries);
    }

    private static Driver driver(Track track) {
        if (track.spring == null) return new TweenDriver(new Transition(track.initial));
        var spec = track.spring;
        var spring = new SpringAnim(spec.stiffness, spec.dampingRatio, spec.positionTolerance, spec.velocityTolerance);
        spring.snapTo(track.initial);
        return new SpringDriver(spring);
    }

    public void target(Map<K, Float> values, FrameTime time, MotionSpec spec) {
        Objects.requireNonNull(spec);
        var targets = Map.copyOf(values);
        if (!targets.keySet().equals(drivers.keySet()) || targets.values().stream().anyMatch(v -> !Float.isFinite(v))) {
            throw new IllegalArgumentException("Target must contain one finite value for every track");
        }
        checkFrame(time);
        drivers.forEach((key, driver) -> driver.target(targets.get(key), time, spec));
    }

    public Map<K, Float> sample(FrameTime time, MotionSpec spec) {
        Objects.requireNonNull(spec);
        checkFrame(time);
        var values = new LinkedHashMap<K, Float>();
        drivers.forEach((key, driver) -> values.put(key, driver.sample(time, spec)));
        return Map.copyOf(values);
    }

    /** Velocity is defined for a spring track. */
    public float velocity(K key) {
        if (drivers.get(key) instanceof SpringDriver driver) return driver.spring.velocity();
        throw new IllegalArgumentException("Track is not a spring: " + key);
    }

    public boolean complete() {
        return drivers.values().stream().allMatch(Driver::complete);
    }

    private void checkFrame(FrameTime time) {
        Objects.requireNonNull(time);
        if (current != null && (time.frameId() < current.frameId() || time.nowNanos() < current.nowNanos()
                || time.frameId() == current.frameId() && time.nowNanos() != current.nowNanos())) {
            throw new IllegalArgumentException("Nonmonotonic motion frame");
        }
        current = time;
    }
}
