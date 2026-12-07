// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import jdk.jfr.Category;
import jdk.jfr.Enabled;
import jdk.jfr.Event;
import jdk.jfr.EventType;
import jdk.jfr.Label;
import jdk.jfr.Name;
import jdk.jfr.StackTrace;

/** Explicit Skija API submissions and completed native ownership handoffs in an opt-in scope. */
@Name("com.atomlib.VulkanGuiBatch")
@Label("AtomLib Vulkan GUI batch")
@Category({"AtomLib", "Rendering"})
@Enabled(false)
@StackTrace(false)
final class VulkanGuiBatchEvent extends Event {
    static final EventType TYPE = EventType.getEventType(VulkanGuiBatchEvent.class);

    String layer;
    int acquiredSurfaces;
    int flushedSurfaces;
    int skijaSubmitCalls;
    int successfulSkijaSubmits;
    int returnedSurfaces;
    int hostHandoffSubmits;
    boolean completed;
    boolean ownershipUnresolved;
}
