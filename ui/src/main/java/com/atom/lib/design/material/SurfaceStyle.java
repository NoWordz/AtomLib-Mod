// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.design.material;

import com.atom.lib.geometry.Rect;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.ClipMode;
import io.github.humbleui.skija.FilterBlurMode;
import io.github.humbleui.skija.GradientStyle;
import io.github.humbleui.skija.MaskFilter;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.Shader;
import io.github.humbleui.types.RRect;
import java.util.List;
import java.util.Objects;
import java.util.function.Consumer;

/**
 * Value-only surface description. Colors are straight ARGB. Measurements use the canvas's
 * local units. Shadows are listed front to back, outside behind the fill and inside above it.
 * No canvas, shader or native handle is retained between paints.
 */
public record SurfaceStyle(Fill fill, Corners corners, Border border, List<Shadow> shadows) {
    public SurfaceStyle {
        Objects.requireNonNull(fill, "fill");
        Objects.requireNonNull(corners, "corners");
        Objects.requireNonNull(border, "border");
        shadows = List.copyOf(shadows);
    }

    public static SurfaceStyle solid(int argb, float radius) {
        return new SurfaceStyle(new Solid(argb), Corners.all(radius), Border.NONE, List.of());
    }

    public sealed interface Fill permits Solid, LinearGradient {}

    public record Solid(int argb) implements Fill {}

    public record Stop(float offset, int argb) {
        public Stop {
            if (!(offset >= 0 && offset <= 1)) throw new IllegalArgumentException("Offset outside [0,1]");
        }
    }

    /** Clockwise CSS degrees, with 0 pointing up. Equal adjacent offsets form a hard stop. */
    public record LinearGradient(float degrees, List<Stop> stops) implements Fill {
        public LinearGradient {
            finite(degrees);
            stops = List.copyOf(stops);
            if (stops.size() < 2) throw new IllegalArgumentException("Expected at least two color stops");
            for (int i = 1; i < stops.size(); i++) {
                if (stops.get(i).offset < stops.get(i - 1).offset)
                    throw new IllegalArgumentException("Unordered color stops");
            }
        }

        private Shader shader(Rect box) {
            double angle = Math.toRadians(degrees % 360);
            double ux = Math.sin(angle), uy = -Math.cos(angle);
            double half = (box.width() * Math.abs(ux) + box.height() * Math.abs(uy)) / 2;
            float x = box.x() + box.width() / 2, y = box.y() + box.height() / 2;
            float dx = (float) (ux * half), dy = (float) (uy * half);
            int[] colors = new int[stops.size()];
            float[] offsets = new float[stops.size()];
            for (int i = 0; i < stops.size(); i++) {
                colors[i] = stops.get(i).argb;
                offsets[i] = stops.get(i).offset;
            }
            return Shader.makeLinearGradient(x - dx, y - dy, x + dx, y + dy,
                    colors, offsets, GradientStyle.DEFAULT.withPremul(true));
        }
    }

    /** Circular corner radii, clockwise. Overlapping radii shrink proportionally. */
    public record Corners(float topLeft, float topRight, float bottomRight, float bottomLeft) {
        public Corners {
            length(topLeft);
            length(topRight);
            length(bottomRight);
            length(bottomLeft);
        }

        public static Corners all(float radius) {
            return new Corners(radius, radius, radius, radius);
        }

        private Corners fit(Rect r) {
            double horizontal = Math.max((double) topLeft + topRight, (double) bottomLeft + bottomRight);
            double vertical = Math.max((double) topLeft + bottomLeft, (double) topRight + bottomRight);
            if (horizontal <= r.width() && vertical <= r.height()) return this;
            double f = Math.min(r.width() / horizontal, r.height() / vertical);
            return new Corners((float) (topLeft * f), (float) (topRight * f),
                    (float) (bottomRight * f), (float) (bottomLeft * f));
        }

        private static float adjust(float radius, float inset) {
            return radius == 0 ? 0 : Math.max(0, radius - inset);
        }

        private RRect shape(Rect r, float inset, float dx, float dy) {
            float w = r.width() - 2 * inset, h = r.height() - 2 * inset;
            if (w <= 0 || h <= 0) return null;
            return RRect.makeXYWH(r.x() + inset + dx, r.y() + inset + dy, w, h,
                    adjust(topLeft, inset), adjust(topRight, inset),
                    adjust(bottomRight, inset), adjust(bottomLeft, inset));
        }
    }

    /** The entire stroke lies inside the supplied bounds. */
    public record Border(float width, int argb) {
        public static final Border NONE = new Border(0, 0);

        public Border {
            length(width);
        }
    }

    /** Blur is the CSS blur radius (twice the Gaussian sigma). Positive spread expands the ink. */
    public record Shadow(float dx, float dy, float blur, float spread, int argb, boolean inset) {
        public Shadow {
            finite(dx);
            finite(dy);
            length(blur);
            finite(spread);
        }
    }

    /** Restrict a synchronous drawing callback to the outer contour, restoring its transforms and clips. */
    public void clip(Canvas canvas, Rect bounds, Consumer<Canvas> draw) {
        Objects.requireNonNull(canvas, "canvas");
        Objects.requireNonNull(draw, "draw");
        if (bounds.width() == 0 || bounds.height() == 0) return;
        int saved = canvas.save();
        try {
            canvas.clipRRect(corners.fit(bounds).shape(bounds, 0, 0, 0), ClipMode.INTERSECT, true);
            draw.accept(canvas);
        } finally {
            canvas.restoreToCount(saved);
        }
    }

    /** Paint one border box and its shadows. The caller's existing clip also applies to outer shadows. */
    public void paint(Canvas canvas, Rect bounds) {
        Objects.requireNonNull(canvas, "canvas");
        if (bounds.width() == 0 || bounds.height() == 0) return;
        Corners radii = corners.fit(bounds);
        var outer = radii.shape(bounds, 0, 0, 0);
        var inner = border.width == 0 ? outer : radii.shape(bounds, border.width, 0, 0);
        try (var paint = new Paint().setAntiAlias(true)) {
            shadows(canvas, bounds, radii, outer, false);
            if (fill instanceof Solid solid) {
                canvas.drawRRect(outer, paint.setColor(solid.argb));
            } else {
                try (var shader = ((LinearGradient) fill).shader(bounds)) {
                    canvas.drawRRect(outer, paint.setShader(shader));
                    paint.setShader(null);
                }
            }
            if (inner != null) shadows(canvas, bounds, radii, inner, true);
            if (border.width > 0 && (border.argb >>> 24) != 0) {
                paint.setColor(border.argb);
                if (inner == null) canvas.drawRRect(outer, paint);
                else canvas.drawDRRect(outer, inner, paint);
            }
        }
    }

    private void shadows(Canvas c, Rect bounds, Corners radii, RRect edge, boolean inset) {
        for (int i = shadows.size() - 1; i >= 0; i--) {
            var s = shadows.get(i);
            if (s.inset != inset || (s.argb >>> 24) == 0) continue;
            var mask = radii.shape(bounds, inset ? border.width + s.spread : -s.spread, s.dx, s.dy);
            if (!inset && mask == null) continue;
            int saved = c.save();
            try {
                c.clipRRect(edge, inset ? ClipMode.INTERSECT : ClipMode.DIFFERENCE, true);
                if (inset && (mask == null || s.blur == 0)) {
                    if (mask != null) c.clipRRect(mask, ClipMode.DIFFERENCE, true);
                    c.drawColor(s.argb);
                    continue;
                }
                try (var blur = s.blur == 0 ? null : MaskFilter.makeBlur(FilterBlurMode.NORMAL, s.blur / 2);
                     var paint = new Paint().setAntiAlias(true).setColor(s.argb)) {
                    if (blur != null) paint.setMaskFilter(blur);
                    if (inset) {
                        // Blur the complement of the hole. Keep the artificial outer edge beyond the kernel.
                        float pad = Math.max(Math.abs(s.dx), Math.abs(s.dy)) + Math.abs(s.spread) + 2 * s.blur + 2;
                        var cover = RRect.makeXYWH(bounds.x() - pad, bounds.y() - pad,
                                bounds.width() + 2 * pad, bounds.height() + 2 * pad, 0);
                        c.drawDRRect(cover, mask, paint);
                    } else {
                        c.drawRRect(mask, paint);
                    }
                }
            } finally {
                c.restoreToCount(saved);
            }
        }
    }

    private static void finite(float n) {
        if (!Float.isFinite(n)) throw new IllegalArgumentException("Expected a finite measurement");
    }

    private static void length(float n) {
        finite(n);
        if (n < 0) throw new IllegalArgumentException("Expected a nonnegative length");
    }
}
