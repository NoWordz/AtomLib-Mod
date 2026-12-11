// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import io.github.humbleui.skija.DirectContext;
import org.lwjgl.opengl.GLCapabilities;

import java.util.function.ToLongFunction;

final class SkijaGlEntrypoints {
    private SkijaGlEntrypoints() {}

    static boolean enabled() {
        return Boolean.parseBoolean(System.getProperty("atomlib.skija.useMinecraftGl", "false"));
    }

    static DirectContext makeContext(GLCapabilities capabilities, ToLongFunction<String> resolver) {
        throw new IllegalStateException("Skija Minecraft GL requires the experiment's patched Java library");
    }
    static DirectContext makeWindowsContext(long module, long getString, long bindFramebuffer) {
        throw new IllegalStateException("Skija Minecraft GL requires a native library with the LWJGL resolver");
    }

}
