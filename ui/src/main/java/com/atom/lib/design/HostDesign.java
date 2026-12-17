// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.design;

import java.util.Objects;

/**
 * Host-owned definitions. Share this instance explicitly between windows of one host.
 * No static registry, observers, native resources or host callbacks.
 */
public final class HostDesign {
    public record Snapshot(long revision, DesignSystem system) {
        public Snapshot { Objects.requireNonNull(system); }
    }
    private volatile Snapshot current;

    public HostDesign(DesignSystem initial) {
        current = new Snapshot(1, initial);
    }
    public Snapshot snapshot() { return current; }
    public synchronized void publish(DesignSystem system) {
        if (!current.system.equals(Objects.requireNonNull(system)))
            current = new Snapshot(Math.incrementExact(current.revision), system);
    }
}
