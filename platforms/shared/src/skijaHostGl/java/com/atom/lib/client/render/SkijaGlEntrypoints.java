// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import io.github.humbleui.skija.DirectContext;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import java.util.function.ToLongFunction;

/** The launcher owns GL. Upstream Skija assembles its own interface on the current context. */
final class SkijaGlEntrypoints {
    private SkijaGlEntrypoints() {}

    static DirectContext makeContext(GLCapabilities capabilities, ToLongFunction<String> resolver) {
        if (GL.getCapabilities() != capabilities) throw new IllegalStateException("GL context changed");
        // SDL can select a different driver. Never borrow a framebuffer from a different interface.
        if (resolver != null) {
            checkAddress("glGetString", resolver.applyAsLong("glGetString"), capabilities.glGetString);
            checkAddress("glBindFramebuffer", resolver.applyAsLong("glBindFramebuffer"), capabilities.glBindFramebuffer);
        }
        return DirectContext.makeGL();
    }

    private static void checkAddress(String name, long resolved, long current) {
        if (resolved == 0 || resolved != current) {
            throw new IllegalStateException("LWJGL address mismatch for " + name);
        }
    }
}
