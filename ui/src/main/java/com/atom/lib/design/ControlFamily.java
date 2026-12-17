// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.design;

import com.atom.lib.font.FontId;
import com.atom.lib.layout.Edges;
import com.atom.lib.layout.LayoutStyle;
import java.util.Objects;

/** Named semantic references are resolved within one DesignSystem. Padding is in layout units. */
public record ControlFamily(String surface, String selectedSurface, String foreground, String accent,
                            FontId font, float fontSize, float minHeight, Edges padding, float gap, String motion) {
    public ControlFamily {
        Objects.requireNonNull(font);
        if (!Float.isFinite(fontSize) || fontSize <= 0) throw new IllegalArgumentException("Invalid font size");
        LayoutStyle.row().spacing(0, gap).padding(padding).limits(0, minHeight, Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY);
        for (String ref : new String[]{surface, selectedSurface, foreground, accent, motion})
            DesignSystem.name(ref);
    }

    /** The row accent fills the traveled part. The thumb diameter also sets the track hit height. */
    public record Slider(ControlFamily row, float trackHeight, float thumbDiameter,
                         String track, String thumb) {
        public Slider {
            Objects.requireNonNull(row);
            if (!(trackHeight > 0 && trackHeight <= thumbDiameter && Float.isFinite(thumbDiameter)))
                throw new IllegalArgumentException("Invalid slider dimensions");
            DesignSystem.name(track);
            DesignSystem.name(thumb);
        }
    }

    /** Equal-width options use the normal and selected surfaces of one control role. */
    public record Segments(ControlFamily option, float gap) {
        public Segments {
            Objects.requireNonNull(option);
            if (!Float.isFinite(gap) || gap < 0) throw new IllegalArgumentException("Invalid segment gap");
        }
    }

    /** Switch travel is derived from track and thumb dimensions, not viewport coordinates. */
    public record Switch(ControlFamily row, float width, float height, float thumbDiameter,
                         String trackOff, String trackOn, String thumb) {
        public Switch {
            Objects.requireNonNull(row);
            if (!(width > height && height >= thumbDiameter && thumbDiameter > 0 && Float.isFinite(width)))
                throw new IllegalArgumentException("Invalid switch dimensions");
            DesignSystem.name(trackOff);
            DesignSystem.name(trackOn);
            DesignSystem.name(thumb);
        }
    }
}
