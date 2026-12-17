// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.design.material;

import com.atom.lib.geometry.Rect;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.EncoderPNG;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.Surface;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javax.imageio.ImageIO;
import org.junit.jupiter.api.Test;
import static com.atom.lib.design.material.SurfaceStyle.*;
import static org.junit.jupiter.api.Assertions.*;

class SurfaceStyleTest {
    private static final Rect BOX = new Rect(12, 12, 40, 32);
    private static final int RED = 0xffff0000, BLUE = 0xff0000ff, WHITE = 0xffffffff;

    private static BufferedImage raster(Consumer<Canvas> draw) throws IOException {
        try (var surface = Surface.makeRaster(ImageInfo.makeN32Premul(64, 56))) {
            Canvas c = surface.getCanvas();
            c.clear(0);
            draw.accept(c);
            try (var image = surface.makeImageSnapshot(); var data = EncoderPNG.encode(image)) {
                return ImageIO.read(new ByteArrayInputStream(data.getBytes()));
            }
        }
    }

    @Test void topOnlyRoundingInsideBorderAndInsetFollowTheContour() throws IOException {
        var style = new SurfaceStyle(new Solid(WHITE), new Corners(9, 9, 0, 0),
                new Border(1, BLUE), List.of(new Shadow(0, 3, 0, 0, RED, true)));
        var image = raster(c -> style.paint(c, BOX));
        assertEquals(0, image.getRGB(12, 12));
        assertEquals(0, image.getRGB(51, 12));
        assertEquals(BLUE, image.getRGB(12, 43));
        assertEquals(BLUE, image.getRGB(51, 43));
        assertEquals(BLUE, image.getRGB(30, 12));
        for (int y = 13; y < 16; y++) assertEquals(RED, image.getRGB(30, y));
        assertEquals(WHITE, image.getRGB(30, 16));
        assertEquals(WHITE, image.getRGB(13, 42));
    }

    @Test void independentCornersClipAndRestoreEvenWhenContentThrows() throws IOException {
        var style = new SurfaceStyle(new Solid(WHITE), new Corners(0, 8, 0, 10), Border.NONE, List.of());
        var image = raster(c -> {
            int saved = c.getSaveCount();
            assertThrows(IllegalStateException.class, () -> style.clip(c, BOX, local -> {
                local.drawColor(RED);
                local.save();
                local.translate(500, 500);
                throw new IllegalStateException("stop");
            }));
            assertEquals(saved, c.getSaveCount());
            solid(BLUE, 0).paint(c, new Rect(0, 0, 2, 2));
        });
        assertEquals(BLUE, image.getRGB(0, 0));
        assertEquals(RED, image.getRGB(12, 12));
        assertEquals(0, image.getRGB(51, 12));
        assertEquals(RED, image.getRGB(51, 43));
        assertEquals(0, image.getRGB(12, 43));
    }

    @Test void frontmostShadowWinsAndAnOuterShadowNeverFillsATransparentBox() throws IOException {
        var shadows = new ArrayList<>(List.of(new Shadow(2, 0, 0, 1, RED, false),
                new Shadow(5, 0, 0, 0, BLUE, false), new Shadow(0, 0, 0, 2, WHITE, true)));
        var style = new SurfaceStyle(new Solid(0), Corners.all(0), Border.NONE, shadows);
        shadows.clear();
        var image = raster(c -> style.paint(c, BOX));
        assertEquals(RED, image.getRGB(53, 26));
        assertEquals(BLUE, image.getRGB(56, 26));
        assertEquals(WHITE, image.getRGB(50, 26));
        assertEquals(0, image.getRGB(49, 26));
        assertEquals(0, image.getRGB(11, 26));
    }

    @Test void blurAndNegativeSpreadReachBothSidesOfBinding() throws IOException {
        var style = new SurfaceStyle(new Solid(0), Corners.all(0), Border.NONE, List.of(
                new Shadow(0, -5, 8, -7, RED, true), new Shadow(0, 3, 6, 0, BLUE, false)));
        var image = raster(c -> style.paint(c, BOX));
        int inner = image.getRGB(32, 43), outer = image.getRGB(32, 45);
        assertTrue((inner >>> 24) > (image.getRGB(32, 38) >>> 24));
        assertEquals(0xff0000, inner & 0xffffff);
        assertTrue((outer >>> 24) > (image.getRGB(32, 51) >>> 24));
        assertEquals(0x0000ff, outer & 0xffffff);
        assertEquals(0, image.getRGB(32, 27));
    }

    @Test void gradientIsImmutableAndUsesLocalCssDirection() throws IOException {
        var stops = new ArrayList<>(List.of(new Stop(0, RED), new Stop(.5f, RED),
                new Stop(.5f, BLUE), new Stop(1, BLUE)));
        var gradient = new LinearGradient(90, stops);
        stops.clear();
        assertThrows(UnsupportedOperationException.class, () -> gradient.stops().clear());
        var style = new SurfaceStyle(gradient, Corners.all(0), Border.NONE, List.of());
        var image = raster(c -> style.paint(c, BOX));
        assertEquals(RED, image.getRGB(31, 24));
        assertEquals(BLUE, image.getRGB(32, 24));
        assertThrows(IllegalArgumentException.class, () -> new LinearGradient(90, List.of(new Stop(1, 0), new Stop(0, 0))));
        assertThrows(IllegalArgumentException.class, () -> new Shadow(0, 0, -1, 0, RED, false));
        assertThrows(IllegalArgumentException.class, () -> solid(WHITE, Float.NaN));
        assertThrows(IllegalArgumentException.class, () -> new Border(-1, 0));
    }
}
