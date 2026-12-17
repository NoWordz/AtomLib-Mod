// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

/** SKIPPED means no destination pixels were written. */
public record LayerPresentation(Status status, String reason) {
    public enum Status { DRAWN, SKIPPED }
    static final LayerPresentation DRAWN = new LayerPresentation(Status.DRAWN, "premultiplied overlay");
    static LayerPresentation skipped(String reason) { return new LayerPresentation(Status.SKIPPED, reason); }
}
