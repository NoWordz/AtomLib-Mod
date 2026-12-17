// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.design;

import com.atom.lib.design.material.SurfaceStyle;
import java.util.Map;
import java.util.Objects;

/** Complete, immutable host definitions. Invalid references fail before publication, never during a partial update. */
public record DesignSystem(Map<String,Integer> colors, Map<String,SurfaceStyle> surfaces,
                           Map<String,MotionFamily> motions, Map<String,UiFamily> families) {
    public DesignSystem {
        colors = copy(colors);
        surfaces = copy(surfaces);
        motions = copy(motions);
        families = copy(families);
        for (var family : families.values()) {
            require(surfaces, family.surface(), "surface");
            for (var action : family.actions().values()) validate(action, colors, surfaces, motions);
            for (var segments : family.segments().values()) validate(segments.option(), colors, surfaces, motions);
            for (var slider : family.sliders().values()) {
                validate(slider.row(), colors, surfaces, motions);
                require(colors, slider.track(), "color");
                require(colors, slider.thumb(), "color");
            }
            for (var toggle : family.switches().values()) {
                validate(toggle.row(), colors, surfaces, motions);
                require(colors, toggle.trackOff(), "color");
                require(colors, toggle.trackOn(), "color");
                require(colors, toggle.thumb(), "color");
            }
        }
    }

    public static DesignSystem empty() { return new DesignSystem(Map.of(), Map.of(), Map.of(), Map.of()); }
    public int color(String role) { return require(colors, role, "color"); }
    public SurfaceStyle surface(String role) { return require(surfaces, role, "surface"); }
    public MotionFamily motion(String role) { return require(motions, role, "motion"); }
    public UiFamily family(String role) { return require(families, role, "UI family"); }

    private static void validate(ControlFamily control, Map<String,Integer> colors,
                                 Map<String,SurfaceStyle> surfaces, Map<String,MotionFamily> motions) {
        require(surfaces, control.surface(), "surface");
        require(surfaces, control.selectedSurface(), "surface");
        require(colors, control.foreground(), "color");
        require(colors, control.accent(), "color");
        require(motions, control.motion(), "motion");
    }
    static void name(String id) {
        if (Objects.requireNonNull(id).isBlank()) throw new IllegalArgumentException("Empty design role");
    }
    static <T> Map<String,T> copy(Map<String,T> map) {
        var values = Map.copyOf(map);
        values.keySet().forEach(DesignSystem::name);
        return values;
    }
    static <T> T require(Map<String,T> map, String key, String kind) {
        var value = map.get(key);
        if (value == null) throw new IllegalArgumentException("Unknown " + kind + ": " + key);
        return value;
    }
}
