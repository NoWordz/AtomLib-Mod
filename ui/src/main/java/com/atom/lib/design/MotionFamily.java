// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.design;

import com.atom.lib.motion.CubicBezier;
import java.util.Objects;

/** Independently timed feedback, travel and tint. Timing values are seconds. */
public record MotionFamily(Timing hover, Timing press, Timing travel, Timing tint) {
    public MotionFamily {
        Objects.requireNonNull(hover);
        Objects.requireNonNull(press);
        Objects.requireNonNull(travel);
        Objects.requireNonNull(tint);
    }

    public record Timing(double seconds, CubicBezier curve) {
        public Timing {
            if (!Double.isFinite(seconds) || seconds <= 0) throw new IllegalArgumentException("Invalid duration");
            Objects.requireNonNull(curve);
        }
    }

    public static MotionFamily standard() {
        var ease = new CubicBezier(.25, .1, .25, 1);
        return new MotionFamily(new Timing(.14, ease), new Timing(.09, ease),
                new Timing(.25, new CubicBezier(.23, 1, .32, 1)), new Timing(.16, ease));
    }
}
