// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.opengl.GL33C.*;

final class MobileGluesScopeTest extends HiddenGlFixture {
    private static final String VERSION = "4.0.0 MobileGlues 2.0.1\u00b7Dev1";
    private static final String RENDERER = "Mali-G76 | ANGLE | Vulkan 1.1.97 | OpenGL ES 3.2";

    @Test void desktopScopeCost() {
        for (boolean skia : new boolean[]{false,true}) {
            long start = 0;
            for (int i=-20; i<100; i++) {
                if (i==0) start=System.nanoTime();
                try (var scope=skia ? GlStateScope.captureSkia() : GlStateScope.capture()) {}
            }
            System.out.println("scope skia="+skia+" ns="+(System.nanoTime()-start)/100
                    +" calls="+GlStateScope.lastCaptureCalls()+"/"+GlStateScope.lastRestoreCalls());
        }
    }

    @Test void affectedProfileOmitsRectangleOnEveryUnit() throws Exception {
        // Emulate the driver strings on a desktop context that can safely bind rectangles.
        var cache = GlStateScope.class.getDeclaredField("cachedDriver");
        cache.setAccessible(true);
        Object old = cache.get(null);
        try {
            for (boolean skia : new boolean[]{false, true}) {
                cache.set(null, null);
                glActiveTexture(GL_TEXTURE1);
                int rectangle = texture(GL_TEXTURE_RECTANGLE);
                int twoD = texture(GL_TEXTURE_2D);
                int units;
                try (var normal = skia ? GlStateScope.captureSkia() : GlStateScope.capture()) {
                    units = normal.capturedTextureUnits();
                    glBindTexture(GL_TEXTURE_RECTANGLE, 0);
                }
                assertEquals(rectangle, glGetInteger(GL_TEXTURE_BINDING_RECTANGLE));
                int queries = GlStateScope.lastCaptureCalls(), restores = GlStateScope.lastRestoreCalls();
                cache.set(null, driver());
                try (var affected = skia ? GlStateScope.captureSkia() : GlStateScope.capture()) {
                    assertEquals(units, affected.capturedTextureUnits());
                    glBindTexture(GL_TEXTURE_RECTANGLE, 0);
                    glBindTexture(GL_TEXTURE_2D, 0);
                    glActiveTexture(GL_TEXTURE0);
                }
                assertEquals(queries - units, GlStateScope.lastCaptureCalls());
                assertEquals(restores - units, GlStateScope.lastRestoreCalls());
                assertEquals(GL_TEXTURE1, glGetInteger(GL_ACTIVE_TEXTURE));
                assertEquals(twoD, glGetInteger(GL_TEXTURE_BINDING_2D));
                assertEquals(0, glGetInteger(GL_TEXTURE_BINDING_RECTANGLE));
                assertEquals(GL_NO_ERROR, glGetError());
            }
        } finally { cache.set(null, old); }
    }

    @Test void exactDriverAndExternalPairs() {
        assertTrue(driver().omitRectangle());
        for (String version : new String[]{null, "", "4.6 NVIDIA", "OpenGL ES 3.2", VERSION + "0", VERSION.replace("2.0.1", "2.0.2")}) {
            assertFalse(GlStateScope.Driver.identify(1, null, version, RENDERER).omitRectangle());
        }
        for (String renderer : new String[]{null, "", "Mali-G76", "ANGLE", RENDERER.replace("G76", "G77"), RENDERER.replace("1.1.97", "1.1.98"), "Mali-G76 | OpenGL ES 3.2", "NVIDIA"}) {
            assertFalse(GlStateScope.Driver.identify(1, null, VERSION, renderer).omitRectangle());
        }
        var external = GlStateScope.skiaPairs(true, true);
        assertArrayEquals(new int[]{GL_TEXTURE_2D, 0x8D65}, external.targets());
        assertArrayEquals(new int[]{GL_TEXTURE_BINDING_2D, 0x8D67}, external.bindings());
        var desktop = GlStateScope.skiaPairs(true, false);
        assertArrayEquals(new int[]{GL_TEXTURE_2D, GL_TEXTURE_RECTANGLE, 0x8D65}, desktop.targets());
        assertArrayEquals(new int[]{GL_TEXTURE_BINDING_2D, GL_TEXTURE_BINDING_RECTANGLE, 0x8D67}, desktop.bindings());
    }

    @Test void recreatedWindowUsesDesktopProfile() throws Exception {
        var cache = GlStateScope.class.getDeclaredField("cachedDriver");
        cache.setAccessible(true);
        Object old = cache.get(null);
        try {
            cache.set(null, driver());
            try (var first = GlStateScope.captureSkia()) {}
            closeHiddenWindow();
            openHiddenWindow();
            int rectangle = texture(GL_TEXTURE_RECTANGLE);
            try (var second = GlStateScope.captureSkia()) { glBindTexture(GL_TEXTURE_RECTANGLE, 0); }
            assertEquals(rectangle, glGetInteger(GL_TEXTURE_BINDING_RECTANGLE));
        } finally { cache.set(null, old); }
    }

    @Test void staleDriverIsReplacedOnEitherIdentityChange() throws Exception {
        var cache = GlStateScope.class.getDeclaredField("cachedDriver");
        cache.setAccessible(true);
        Object old = cache.get(null);
        try {
            for (var stale : new GlStateScope.Driver[]{new GlStateScope.Driver(GlContext.current()+1, GL.getCapabilities(), true),
                    new GlStateScope.Driver(GlContext.current(), null, true)}) {
                cache.set(null, stale);
                try (var scope = GlStateScope.captureSkia()) { assertNotSame(stale, cache.get(null)); }
                Object current = cache.get(null);
                try (var scope = GlStateScope.capture()) { assertSame(current, cache.get(null)); }
            }
        } finally { cache.set(null, old); }
    }

    @Test void highUnitSurvivesNestedExceptionalExit() throws Exception {
        var cache = GlStateScope.class.getDeclaredField("cachedDriver");
        cache.setAccessible(true);
        Object old = cache.get(null);
        try {
            var affected = driver();
            cache.set(null, affected);
            int high = Math.min(32, glGetInteger(GL_MAX_TEXTURE_IMAGE_UNITS)) - 1;
            glActiveTexture(GL_TEXTURE0 + high);
            int host = texture(GL_TEXTURE_2D), sampler = sampler();
            glBindSampler(high, sampler);
            int cube = texture(GL_TEXTURE_CUBE_MAP);
            int array = texture(GL_TEXTURE_2D_MULTISAMPLE_ARRAY);
            var failure = new RuntimeException("draw failed");
            assertSame(failure, assertThrows(RuntimeException.class, () -> {
                try (var full = GlStateScope.capture()) {
                    glBindTexture(GL_TEXTURE_CUBE_MAP, 0);
                    glBindTexture(GL_TEXTURE_2D_MULTISAMPLE_ARRAY, 0);
                    try (var skia = GlStateScope.captureSkia()) {
                        glBindTexture(GL_TEXTURE_2D, 0);
                        glBindSampler(high, 0);
                        try (var layer = GlStateScope.captureLayer()) { glActiveTexture(GL_TEXTURE0); }
                        throw failure;
                    } finally {
                        assertEquals(host, glGetInteger(GL_TEXTURE_BINDING_2D));
                        assertEquals(sampler, glGetIntegeri(GL_SAMPLER_BINDING, high));
                    }
                }
            }));
            assertEquals(GL_TEXTURE0 + high, glGetInteger(GL_ACTIVE_TEXTURE));
            assertEquals(cube, glGetInteger(GL_TEXTURE_BINDING_CUBE_MAP));
            assertEquals(array, glGetInteger(GL_TEXTURE_BINDING_2D_MULTISAMPLE_ARRAY));
            assertEquals(GL_NO_ERROR, glGetError());
        } finally { cache.set(null, old); }
    }

    private GlStateScope.Driver driver() {
        return GlStateScope.Driver.identify(GlContext.current(), GL.getCapabilities(), VERSION, RENDERER);
    }
}
