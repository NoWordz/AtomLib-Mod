// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

/** Only REDRAWN and REUSED publish a complete layer for the requested revision. */
public record LayerUpdate(Status status, String reason) {
    public enum Status { REUSED, REDRAWN, UNAVAILABLE }
    static final LayerUpdate HIT = new LayerUpdate(Status.REUSED, "unchanged");
    static final LayerUpdate DRAW = new LayerUpdate(Status.REDRAWN, "submitted");
    static LayerUpdate unavailable(String reason) { return new LayerUpdate(Status.UNAVAILABLE, reason); }
}
