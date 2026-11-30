// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import java.util.Objects;
import java.util.function.LongSupplier;

/** Native context identity for GL scopes, atlases and borrowed frames. */
public final class GlContext {
    private static volatile LongSupplier currentContext = () -> org.lwjgl.glfw.GLFW.glfwGetCurrentContext();

    private GlContext() {}

    /** The platform installs its window provider before the first render pass. */
    public static void setProvider(LongSupplier provider) {
        currentContext = Objects.requireNonNull(provider);
    }

    public static long current() {
        return currentContext.getAsLong();
    }
}
