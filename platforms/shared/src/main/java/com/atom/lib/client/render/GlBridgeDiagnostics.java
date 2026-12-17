// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import jdk.jfr.Category;
import jdk.jfr.Enabled;
import jdk.jfr.Event;
import jdk.jfr.EventType;
import jdk.jfr.Label;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;
import jdk.jfr.Timespan;

/** Opt-in CPU wall-clock phases for one OpenGL draw or detached recording. */
@Name("com.atomlib.GlBridgePass")
@Label("AtomLib OpenGL bridge pass")
@Category("AtomLib")
@StackTrace(false)
@Enabled(false)
final class GlBridgeDiagnostics extends Event {
    private static final EventType TYPE = EventType.getEventType(GlBridgeDiagnostics.class);

    long startedAtNanos;
    @Timespan(Timespan.NANOSECONDS) long captureNanos;
    @Timespan(Timespan.NANOSECONDS) long normalizeNanos;
    @Timespan(Timespan.NANOSECONDS) long resetNanos;
    @Timespan(Timespan.NANOSECONDS) long rebuildNanos;
    @Timespan(Timespan.NANOSECONDS) long painterNanos;
    boolean painterCalled;
    String path;
    @Timespan(Timespan.NANOSECONDS) long submitNanos;
    @Timespan(Timespan.NANOSECONDS) long restoreNanos;
    int captureNativeCalls;
    int captureTextureUnits;
    int normalizeNativeCalls;
    int restoreNativeCalls;
    boolean fastState;
    boolean indexedTextureCapture;
    boolean fullState;
    boolean recording;
    boolean contextCreated;
    boolean targetRebuilt;
    boolean pendingImageReads;
    String host;
    int hostIdentity;
    String layer;
    long generation;
    long resourceGeneration;
    String targetReason;
    int submissions;
    boolean submitted;
    boolean success;

    static GlBridgeDiagnostics start(boolean fullState, boolean recording) {
        if (!TYPE.isEnabled()) return null;
        var event = new GlBridgeDiagnostics();
        event.fullState = fullState;
        event.recording = recording;
        event.startedAtNanos = System.nanoTime();
        event.begin();
        return event;
    }
}
