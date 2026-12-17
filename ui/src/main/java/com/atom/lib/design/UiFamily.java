// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.design;

import com.atom.lib.layout.ResponsiveLayout;
import java.util.Map;
import java.util.Objects;

/** One UI family can assign different roles to the same control type. */
public record UiFamily(String surface, ResponsiveLayout layout,
                       Map<String, ControlFamily> actions, Map<String, ControlFamily.Switch> switches,
                       Map<String, ControlFamily.Slider> sliders, Map<String, ControlFamily.Segments> segments) {
    public UiFamily(String surface, ResponsiveLayout layout, Map<String, ControlFamily> actions,
                    Map<String, ControlFamily.Switch> switches) {
        this(surface, layout, actions, switches, Map.of(), Map.of());
    }

    public UiFamily {
        DesignSystem.name(surface);
        Objects.requireNonNull(layout);
        actions = DesignSystem.copy(actions);
        switches = DesignSystem.copy(switches);
        sliders = DesignSystem.copy(sliders);
        segments = DesignSystem.copy(segments);
    }
    public ControlFamily.Slider slider(String role) { return DesignSystem.require(sliders, role, "slider"); }
    public ControlFamily.Segments segments(String role) { return DesignSystem.require(segments, role, "segments"); }
    public ControlFamily action(String role) { return DesignSystem.require(actions, role, "action"); }
    public ControlFamily.Switch toggle(String role) { return DesignSystem.require(switches, role, "switch"); }
}
