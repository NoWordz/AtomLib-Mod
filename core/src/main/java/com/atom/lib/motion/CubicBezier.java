// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.motion;

/**
 * CSS cubic-bezier(x1,y1,x2,y2) on a normalized timeline. Only the time controls are
 * restricted to [0,1]. Output may undershoot zero or overshoot one.
 */
public record CubicBezier(double x1, double y1, double x2, double y2) implements MotionTimeline.Curve {
    public CubicBezier {
        if (!(x1 >= 0 && x1 <= 1 && x2 >= 0 && x2 <= 1) || !Double.isFinite(y1) || !Double.isFinite(y2))
            throw new IllegalArgumentException("Expected finite controls with x1 and x2 in [0,1]");
    }

    /** Hold the endpoints outside the segment. Invert the time coordinate before evaluating y. */
    @Override public double at(double t) {
        if (!Double.isFinite(t)) throw new IllegalArgumentException("Expected finite time");
        if (t <= 0) return 0;
        if (t >= 1) return 1;
        if (x1 == y1 && x2 == y2) return t;
        return coordinate(parameter(t), y1, y2);
    }

    private static double coordinate(double u, double a, double b) {
        double v = 1 - u;
        return (3 * v * v * u) * a + (3 * v * u * u) * b + u * u * u;
    }

    private double parameter(double t) {
        // At the only possible interior stationary point x(u) = 1/2 + 4(u-1/2)^3.
        if (x1 == 1 && x2 == 0) return .5 + Math.cbrt((t - .5) / 4);
        if (x1 == 0 && x2 == 0) return Math.cbrt(t);
        if (x1 == 1 && x2 == 1) return 1 - Math.cbrt(1 - t);
        double lo = 0, hi = 1, u = t;
        // Keep a bracket even during Newton steps. Flat endpoints fall back to bisection.
        for (int i = 0; i < 60; i++) {
            double error = coordinate(u, x1, x2) - t;
            if (error == 0) return u;
            if (error < 0) lo = u;
            else hi = u;
            if (i < 8) {
                double v = 1 - u;
                double slope = 3 * (v * v * x1 + 2 * v * u * (x2 - x1) + u * u * (1 - x2));
                double next = u - error / slope;
                if (next == u) return u;
                if (next > lo && next < hi) {
                    u = next;
                    continue;
                }
            }
            u = (lo + hi) / 2;
        }
        return u;
    }
}
