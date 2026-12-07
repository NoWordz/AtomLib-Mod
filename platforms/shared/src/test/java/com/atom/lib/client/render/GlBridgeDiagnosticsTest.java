// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.AtomLibRuntime;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordedEvent;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.opengl.GL33C.*;

final class GlBridgeDiagnosticsTest extends HiddenGlFixture {
    private static final String EVENT = "com.atomlib.GlBridgePass";
    @TempDir Path directory;

    @Test void recordingWithoutOptInDoesNotEmitBridgeEvents() throws Exception {
        Path file = directory.resolve("disabled.jfr");
        FramebufferTarget target = framebuffer(16, 16);
        try (Recording recording = new Recording();
             var runtime = AtomLibRuntime.open("gl-bridge-diagnostics-disabled");
             var bridge = new SkijaRenderBridge(runtime)) {
            recording.start();
            bridge.draw(target, canvas -> canvas.clear(0xff102030));
            recording.stop();
            recording.dump(file);
        }
        assertTrue(readEvents(file).isEmpty());
    }

    @Test void recordsRealStagesAndOnlyNecessaryNormalizationWrites() throws Exception {
        Path file = directory.resolve("stages.jfr");
        FramebufferTarget target = framebuffer(16, 16);
        int pack = buffer(), unpack = buffer();
        boolean initialFastState = SkijaRenderBridge.fastState();
        try (Recording recording = new Recording();
             var runtime = AtomLibRuntime.open("gl-bridge-diagnostics-stages");
             var bridge = new SkijaRenderBridge(runtime)) {
            recording.enable(EVENT);
            recording.start();
            SkijaRenderBridge.setFastState(false);
            glPixelStorei(GL_PACK_ALIGNMENT, 1);
            glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
            bridge.draw(target, canvas -> canvas.clear(0xff102030));
            assertEquals(1, glGetInteger(GL_PACK_ALIGNMENT));
            assertEquals(1, glGetInteger(GL_UNPACK_ALIGNMENT));

            SkijaRenderBridge.setFastState(true);
            glPixelStorei(GL_PACK_ALIGNMENT, 8);
            glPixelStorei(GL_UNPACK_SKIP_PIXELS, 3);
            glBindBuffer(GL_PIXEL_PACK_BUFFER, pack);
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, unpack);
            bridge.draw(target, canvas -> {
                assertEquals(1, glGetInteger(GL_PACK_ALIGNMENT));
                assertEquals(0, glGetInteger(GL_UNPACK_SKIP_PIXELS));
                assertEquals(0, glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING));
                assertEquals(0, glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING));
                canvas.clear(0xff102030);
            });
            assertEquals(8, glGetInteger(GL_PACK_ALIGNMENT));
            assertEquals(3, glGetInteger(GL_UNPACK_SKIP_PIXELS));
            assertEquals(pack, glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING));
            assertEquals(unpack, glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING));

            var failure = new IllegalStateException("probe painter");
            assertSame(failure, assertThrows(IllegalStateException.class,
                    () -> bridge.draw(target, canvas -> { throw failure; })));
            assertEquals(pack, glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING));
            assertEquals(unpack, glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING));
            assertEquals(GL_NO_ERROR, glGetError());
            recording.stop();
            recording.dump(file);
        } finally {
            SkijaRenderBridge.setFastState(initialFastState);
        }
        List<RecordedEvent> events = readEvents(file);
        assertEquals(3, events.size());
        assertEvent(events.get(0), false, true, true, 0);
        assertEvent(events.get(1), true, true, false, 4);
        assertEvent(events.get(2), true, false, false, 4);
    }

    private static List<RecordedEvent> readEvents(Path file) throws Exception {
        return RecordingFile.readAllEvents(file).stream()
                .filter(event -> event.getEventType().getName().equals(EVENT))
                .sorted(java.util.Comparator.comparingLong(event -> event.getLong("startedAtNanos"))).toList();
    }

    private static void assertEvent(RecordedEvent event, boolean fast, boolean success, boolean rebuilt, int writes) {
        assertEquals(fast, event.getBoolean("fastState"));
        assertEquals(success, event.getBoolean("success"));
        assertEquals(rebuilt, event.getBoolean("targetRebuilt"));
        assertEquals(writes, event.getInt("normalizeNativeCalls"));
        assertTrue(event.getInt("captureNativeCalls") > 0);
        assertTrue(event.getInt("restoreNativeCalls") > 0);
        for (String field : List.of("captureNanos", "normalizeNanos", "resetNanos", "submitNanos", "restoreNanos")) {
            assertTrue(event.getDuration(field).toNanos() > 0, field);
        }
    }
}
