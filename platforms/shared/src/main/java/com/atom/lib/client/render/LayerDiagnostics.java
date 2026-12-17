// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import jdk.jfr.*;

@Name("com.atomlib.GpuLayer")
@Category("AtomLib")
@StackTrace(false)
@Enabled(false)
final class LayerDiagnostics extends Event {
    private static final EventType TYPE = EventType.getEventType(LayerDiagnostics.class);
    String host;
    int hostIdentity;
    String layer;
    int layerIdentity;
    long resourceGeneration;
    long revision;
    String operation;
    String reason;
    @DataAmount(DataAmount.BYTES) long allocatedBytes;
    @DataAmount(DataAmount.BYTES) long releasedBytes;

    static void emit(GpuLayer layer, String operation, String reason, long revision, long change) {
        if (!TYPE.isEnabled()) return;
        var event = new LayerDiagnostics();
        event.host = layer.host.modId;
        event.hostIdentity = System.identityHashCode(layer.host);
        event.layer = layer.label;
        event.layerIdentity = System.identityHashCode(layer);
        event.resourceGeneration = layer.host.bridge.resourceGeneration();
        event.operation = operation;
        event.reason = reason;
        event.revision = revision;
        event.allocatedBytes = Math.max(0, change);
        event.releasedBytes = Math.max(0, -change);
        event.commit();
    }
}
