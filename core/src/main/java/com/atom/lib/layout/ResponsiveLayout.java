// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.layout;

import com.atom.lib.geometry.Viewport;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/** Ordered, independent constraints on the logical viewport. Later matches only replace specified fields. */
public record ResponsiveLayout(LayoutStyle base, List<Rule> rules) {
    public ResponsiveLayout {
        Objects.requireNonNull(base);
        rules = List.copyOf(rules);
    }
    public ResponsiveLayout(LayoutStyle base) { this(base, List.of()); }

    /** Null direction, padding or gap inherits the previously resolved value. */
    public record Rule(float maxWidth, float maxHeight, LayoutStyle.Direction direction, Edges padding, Float gap) {
        public Rule {
            if (!(maxWidth > 0 && maxHeight > 0)) throw new IllegalArgumentException("Invalid viewport bound");
            if (direction == null && padding == null && gap == null) throw new IllegalArgumentException("Empty rule");
            if (padding != null) LayoutStyle.column().padding(padding);
            if (gap != null && (!Float.isFinite(gap) || gap < 0)) throw new IllegalArgumentException("Invalid gap");
        }
    }

    public ResponsiveLayout when(Rule rule) {
        var copy = new ArrayList<>(rules);
        copy.add(rule);
        return new ResponsiveLayout(base, copy);
    }

    public LayoutStyle resolve(Viewport viewport) {
        Objects.requireNonNull(viewport);
        var style = base;
        for (var rule : rules) {
            if (viewport.width() > rule.maxWidth || viewport.height() > rule.maxHeight) continue;
            if (rule.direction != null) style = style.direction(rule.direction);
            if (rule.gap != null) style = style.spacing(0, rule.gap).padding(style.padding());
            if (rule.padding != null) style = style.padding(rule.padding);
        }
        return style;
    }
}
