// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.AtomLibRuntime;
import io.github.humbleui.skija.ClipMode;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.types.RRect;
import io.github.humbleui.types.Rect;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.FunctionProvider;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.IntFunction;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.opengl.GL33C.*;

final class IndexedTextureCaptureTest extends HiddenGlFixture {
    private static final String EVENT = "com.atomlib.GlBridgePass";
    private static final String PROPERTY = "atomlib.glscope.indexedTextureCapture";
    @TempDir Path directory;

    @Test void indexedTextureCaptureDefaultsOff() {
        Assumptions.assumeTrue(System.getProperty(PROPERTY) == null);
        assertFalse(GlStateScope.indexedTextureCaptureEnabled());
    }

    @Test void indexedAndLegacyDrawRestoreStateAndReturnIdenticalRawRgba() throws Exception {
        var capabilities = GL.getCapabilities();
        var extensions = currentExtensions();
        Assumptions.assumeTrue(capabilities.OpenGL45 || capabilities.GL_ARB_direct_state_access,
                "This context must expose indexed desktop texture queries");
        Assumptions.assumeFalse(extensions.contains("GL_OES_EGL_image_external"),
                "External texture contexts use legacy capture");

        var target = framebuffer(48, 48);
        var state = hostState();
        var jfr = directory.resolve("indexed.jfr");
        boolean old = GlStateScope.indexedTextureCaptureEnabled();
        byte[] legacy, indexed;
        try (Recording recording = new Recording();
             var runtime = AtomLibRuntime.open("indexed-texture-capture");
             var bridge = new SkijaRenderBridge(runtime)) {
            recording.enable(EVENT);
            recording.start();
            legacy = drawAndRead(bridge, target, state, false);
            indexed = drawAndRead(bridge, target, state, true);
            recording.stop();
            recording.dump(jfr);
        } finally {
            GlStateScope.setIndexedTextureCapture(old);
        }

        assertArrayEquals(legacy, indexed);
        assertEquals(48 * 48 * 4, indexed.length);
        List<RecordedEvent> events = RecordingFile.readAllEvents(jfr).stream()
                .filter(event -> event.getEventType().getName().equals(EVENT))
                .sorted(Comparator.comparingLong(event -> event.getLong("startedAtNanos"))).toList();
        assertEquals(2, events.size());
        var before = events.get(0);
        var after = events.get(1);
        assertFalse(before.getBoolean("indexedTextureCapture"));
        assertTrue(after.getBoolean("indexedTextureCapture"));
        int units = state.scratchUnit() + 1;
        assertEquals(units, before.getInt("captureTextureUnits"));
        assertEquals(units, after.getInt("captureTextureUnits"));
        assertEquals(units + 1, before.getInt("captureNativeCalls") - after.getInt("captureNativeCalls"));
        assertEquals(before.getInt("restoreNativeCalls"), after.getInt("restoreNativeCalls"));
        System.out.printf("DSA_CAPTURE_EVIDENCE units=%d capture_calls=%d->%d restore_calls=%d->%d rgba_bytes=%d%n",
                units, before.getInt("captureNativeCalls"), after.getInt("captureNativeCalls"),
                before.getInt("restoreNativeCalls"), after.getInt("restoreNativeCalls"), indexed.length);
    }

    @Test void requestedDsaExecutesLegacyCaptureWhenDesktopDsaIsUnavailable() throws Exception {
        var original = GL.getCapabilities();
        var state = hostState();
        boolean old = GlStateScope.indexedTextureCaptureEnabled();
        try {
            GL.setCapabilities(withoutDsa());
            assertFalse(GL.getCapabilities().OpenGL45);
            assertFalse(GL.getCapabilities().GL_ARB_direct_state_access);
            assertTrue(GL.getCapabilities().OpenGL32);
            GlStateScope.setIndexedTextureCapture(false);
            state.install();
            int legacyCalls;
            try (var scope = GlStateScope.captureSkia()) {
                assertFalse(scope.usedIndexedTextureCapture());
                legacyCalls = scope.captureNativeCalls();
            }
            state.assertRestored();
            GlStateScope.setIndexedTextureCapture(true);
            try (var scope = GlStateScope.captureSkia()) {
                assertFalse(scope.usedIndexedTextureCapture());
                assertEquals(legacyCalls, scope.captureNativeCalls());
                assertEquals(GL_TEXTURE0 + state.activeUnit(), glGetInteger(GL_ACTIVE_TEXTURE));
                glActiveTexture(GL_TEXTURE0 + state.scratchUnit());
                glBindTexture(GL_TEXTURE_2D, 0);
                glBindTexture(GL_TEXTURE_RECTANGLE, 0);
                glBindSampler(state.scratchUnit(), 0);
                glBindFramebuffer(GL_FRAMEBUFFER, 0);
            }
            state.assertRestored();
            assertEquals(GL_NO_ERROR, glGetError());
            System.out.printf("DSA_FALLBACK_EVIDENCE requested=true selected=false capture_calls=%d%n", legacyCalls);
        } finally {
            GL.setCapabilities(original);
            GlStateScope.setIndexedTextureCapture(old);
        }
    }

    @Test void samplerBatchRestoresEveryCoveredBindingAndPreservesRenderedPixels() {
        var caps = GL.getCapabilities();
        Assumptions.assumeTrue((caps.OpenGL44 || caps.GL_ARB_multi_bind) && caps.glBindSamplers != 0);
        var target = framebuffer(48, 48);
        var state = hostState();
        boolean oldBatch = GlStateScope.batchSamplersEnabled();
        boolean oldIndexed = GlStateScope.indexedTextureCaptureEnabled();
        try (var runtime = AtomLibRuntime.open("sampler-batch");
             var bridge = new SkijaRenderBridge(runtime)) {
            GlStateScope.setBatchSamplers(false);
            byte[] legacy = drawAndRead(bridge, target, state, false);
            int legacyCalls = GlStateScope.lastRestoreCalls();

            GlStateScope.setBatchSamplers(true);
            byte[] batched = drawAndRead(bridge, target, state, false);
            assertArrayEquals(legacy, batched);
            assertEquals(state.scratchUnit(), legacyCalls - GlStateScope.lastRestoreCalls());

            state.install();
            int transientSampler = sampler();
            try (var scope = GlStateScope.captureSkia()) {
                glBindSampler(0, transientSampler);
                glBindSampler(state.scratchUnit(), 0);
            }
            assertEquals(0, glGetIntegeri(GL_SAMPLER_BINDING, 0));
            state.assertRestored();
            assertEquals(GL_NO_ERROR, glGetError());
        } finally {
            GlStateScope.setBatchSamplers(oldBatch);
            GlStateScope.setIndexedTextureCapture(oldIndexed);
        }
    }

    @Test void samplerBatchFallsBackForSparseUnitsAndMissingCapabilities() throws Exception {
        var state = hostState();
        int gap = 3;
        Assumptions.assumeTrue(state.scratchUnit() > gap);
        var original = GL.getCapabilities();
        boolean oldBatch = GlStateScope.batchSamplersEnabled();
        boolean oldSlim = GlStateScope.slimSnapshot();
        boolean oldVerify = GlStateScope.verifySlimEnabled();
        int oldUnits = GlStateScope.slimTextureUnits();
        try {
            GlStateScope.setSlimSnapshot(true);
            GlStateScope.setVerifySlim(false);
            GlStateScope.setBatchSamplers(true);
            GlStateScope.setSlimTextureUnits(2);
            state.install();
            int outside = sampler();
            glBindSampler(gap, outside);
            int sparseCalls;
            try (var scope = GlStateScope.captureSkia()) {
                assertEquals(3, scope.capturedTextureUnits());
                glBindSampler(state.scratchUnit(), 0);
            }
            sparseCalls = GlStateScope.lastRestoreCalls();
            assertEquals(outside, glGetIntegeri(GL_SAMPLER_BINDING, gap));
            state.assertRestored();
            GlStateScope.setBatchSamplers(false);
            try (var scope = GlStateScope.captureSkia()) {}
            assertEquals(sparseCalls, GlStateScope.lastRestoreCalls());

            GlStateScope.setVerifySlim(true);
            GlStateScope.setBatchSamplers(true);
            try (var scope = GlStateScope.captureSkia()) {
                assertEquals(state.scratchUnit() + 1, scope.capturedTextureUnits());
                glBindSampler(gap, 0);
            }
            assertTrue(GlStateScope.lastSlimViolation().contains("sampler[" + gap + "]"));
            assertEquals(outside, glGetIntegeri(GL_SAMPLER_BINDING, gap));
            try (var scope = GlStateScope.captureSkia()) {}
            assertNull(GlStateScope.lastSlimViolation());
            GlStateScope.setVerifySlim(false);

            GlStateScope.setSlimTextureUnits(0);
            GlStateScope.setBatchSamplers(false);
            GL.setCapabilities(withoutDsa());
            assertFalse(GL.getCapabilities().OpenGL44);
            assertFalse(GL.getCapabilities().GL_ARB_multi_bind);
            try (var scope = GlStateScope.captureSkia()) {}
            int legacyCalls = GlStateScope.lastRestoreCalls();
            GlStateScope.setBatchSamplers(true);
            try (var scope = GlStateScope.captureSkia()) {
                glBindSampler(state.scratchUnit(), 0);
            }
            assertEquals(legacyCalls, GlStateScope.lastRestoreCalls());
            assertEquals(outside, glGetIntegeri(GL_SAMPLER_BINDING, gap));
            state.assertRestored();
            assertEquals(GL_NO_ERROR, glGetError());
        } finally {
            GL.setCapabilities(original);
            GlStateScope.setBatchSamplers(oldBatch);
            GlStateScope.setSlimSnapshot(oldSlim);
            GlStateScope.setVerifySlim(oldVerify);
            GlStateScope.setSlimTextureUnits(oldUnits);
        }
    }

    private byte[] drawAndRead(SkijaRenderBridge bridge, FramebufferTarget target, HostState state, boolean indexed) {
        GlStateScope.setIndexedTextureCapture(indexed);
        state.install();
        bridge.draw(target, canvas -> {
            canvas.clear(0xff102030);
            canvas.save();
            try (var paint = new Paint().setAntiAlias(true).setColor(0xa06532b8)) {
                canvas.clipRRect(RRect.makeXYWH(4, 5, 38, 36, 9), ClipMode.INTERSECT, true);
                canvas.drawRect(Rect.makeXYWH(0, 0, 45, 45), paint);
                paint.setColor(0x8020dc65);
                canvas.drawCircle(28, 24, 16, paint);
            } finally {
                canvas.restore();
            }
        });
        state.assertRestored();

        glBindFramebuffer(GL_READ_FRAMEBUFFER, target.framebuffer());
        var buffer = BufferUtils.createByteBuffer(target.width() * target.height() * 4);
        glReadPixels(0, 0, target.width(), target.height(), GL_RGBA, GL_UNSIGNED_BYTE, buffer);
        assertEquals(GL_NO_ERROR, glGetError());
        var rgba = new byte[buffer.remaining()];
        buffer.get(rgba);
        return rgba;
    }

    private HostState hostState() {
        int draw = framebuffer(8, 8).framebuffer();
        int read = framebuffer(8, 8).framebuffer();
        int scratch = Math.min(32, glGetInteger(GL_MAX_TEXTURE_IMAGE_UNITS)) - 1;
        int active = glGetInteger(GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS) - 1;
        glActiveTexture(GL_TEXTURE0 + scratch);
        int texture2d = texture(GL_TEXTURE_2D);
        int rectangle = texture(GL_TEXTURE_RECTANGLE);
        glActiveTexture(GL_TEXTURE0 + active);
        int highCube = texture(GL_TEXTURE_CUBE_MAP);
        return new HostState(draw, read, scratch, active, texture2d, rectangle, sampler(), highCube);
    }

    private record HostState(int drawFbo, int readFbo, int scratchUnit, int activeUnit,
                             int texture2d, int rectangle, int sampler, int highCube) {
        void install() {
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, drawFbo);
            glBindFramebuffer(GL_READ_FRAMEBUFFER, readFbo);
            glReadBuffer(GL_NONE);
            glActiveTexture(GL_TEXTURE0 + scratchUnit);
            glBindTexture(GL_TEXTURE_2D, texture2d);
            glBindTexture(GL_TEXTURE_RECTANGLE, rectangle);
            glBindSampler(scratchUnit, sampler);
            glActiveTexture(GL_TEXTURE0 + activeUnit);
            glBindTexture(GL_TEXTURE_CUBE_MAP, highCube);
        }

        void assertRestored() {
            assertEquals(drawFbo, glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(readFbo, glGetInteger(GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(GL_NONE, glGetInteger(GL_READ_BUFFER));
            assertEquals(GL_TEXTURE0 + activeUnit, glGetInteger(GL_ACTIVE_TEXTURE));
            assertEquals(highCube, glGetInteger(GL_TEXTURE_BINDING_CUBE_MAP));
            assertEquals(sampler, glGetIntegeri(GL_SAMPLER_BINDING, scratchUnit));
            glActiveTexture(GL_TEXTURE0 + scratchUnit);
            assertEquals(texture2d, glGetInteger(GL_TEXTURE_BINDING_2D));
            assertEquals(rectangle, glGetInteger(GL_TEXTURE_BINDING_RECTANGLE));
            glActiveTexture(GL_TEXTURE0 + activeUnit);
        }
    }

    private static Set<String> currentExtensions() {
        Set<String> extensions = new HashSet<>();
        for (int i = 0, count = glGetInteger(GL_NUM_EXTENSIONS); i < count; i++) {
            extensions.add(glGetStringi(GL_EXTENSIONS, i));
        }
        return extensions;
    }

    // Use real legacy GL calls under a capability view without DSA. The test
    // machine can expose ARB DSA even when GLFW requests a 3.3 context.
    private static GLCapabilities withoutDsa() throws ReflectiveOperationException {
        Set<String> extensions = currentExtensions();
        extensions.remove("GL_ARB_direct_state_access");
        extensions.remove("GL_ARB_multi_bind");
        extensions.addAll(List.of("OpenGL11", "OpenGL12", "OpenGL13", "OpenGL14", "OpenGL15",
                "OpenGL20", "OpenGL21", "OpenGL30", "OpenGL31", "OpenGL32", "OpenGL33"));
        var constructor = GLCapabilities.class.getDeclaredConstructor(
                FunctionProvider.class, Set.class, boolean.class, IntFunction.class);
        constructor.setAccessible(true);
        return constructor.newInstance(GL.getFunctionProvider(), extensions, false,
                (IntFunction<org.lwjgl.PointerBuffer>) BufferUtils::createPointerBuffer);
    }
}
