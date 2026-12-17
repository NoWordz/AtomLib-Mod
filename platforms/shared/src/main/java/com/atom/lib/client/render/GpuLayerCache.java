// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import java.util.LinkedHashMap;

/** Per-lease LRU. Only resident layers are tracked. Unallocated handles own no native storage. */
final class GpuLayerCache {
    private final LinkedHashMap<GpuLayer, Boolean> resident = new LinkedHashMap<>(8, .75f, true);
    private final long budget;
    private long used;

    GpuLayerCache(long budget) { this.budget = budget; }

    long budget() { return budget; }

    boolean reserve(GpuLayer layer) {
        if (layer.bytes > budget) return false;
        while (layer.bytes > budget - used) {
            GpuLayer victim = null;
            for (var entry : resident.keySet()) {
                if (entry.canRetire()) { victim = entry; break; }
            }
            if (victim == null) return false;
            victim.retire("evicted");
        }
        used += layer.bytes;
        resident.put(layer, true);
        return true;
    }

    void touch(GpuLayer layer) { resident.get(layer); }

    void release(GpuLayer layer) {
        if (resident.remove(layer) != null) used -= layer.bytes;
    }

    void clear() {
        for (var layer : java.util.List.copyOf(resident.keySet())) layer.retire("host close");
    }
}
