// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import io.github.humbleui.skija.DirectContext;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.Platform;
import org.lwjgl.system.SharedLibrary;

import java.util.function.ToLongFunction;

final class SkijaGlEntrypoints {
    private SkijaGlEntrypoints() {}

    static boolean enabled() {
        return true;
    }

    static DirectContext makeContext(GLCapabilities capabilities, ToLongFunction<String> resolver) {
        try {
            if (resolver == null) {
                var provider = GL.getFunctionProvider();
                // Only the stock LWJGL provider for opengl32 uses this native shortcut.
                if (Platform.get() == Platform.WINDOWS && provider instanceof SharedLibrary library
                        && provider.getClass().getName().equals("org.lwjgl.opengl.GL$1")) {
                    String name = library.getName();
                    if ("opengl32.dll".equalsIgnoreCase(name) || "opengl32".equalsIgnoreCase(name)) {
                        checkAddress("glGetString", provider.getFunctionAddress("glGetString"), capabilities.glGetString);
                        checkAddress("glBindFramebuffer", provider.getFunctionAddress("glBindFramebuffer"), capabilities.glBindFramebuffer);
                        var context = makeWindowsContext(
                                library.address(), capabilities.glGetString, capabilities.glBindFramebuffer);
                        if (context != null) return context;
                    }
                }
                resolver = provider::getFunctionAddress;
            }
            checkAddress("glGetString", resolver.applyAsLong("glGetString"), capabilities.glGetString);
            checkAddress("glBindFramebuffer", resolver.applyAsLong("glBindFramebuffer"), capabilities.glBindFramebuffer);
            var hostGl = resolver;
            // A GLX provider can return non-callable stubs for EGL queries.
            // The bridge borrows OpenGL from LWJGL, without borrowing an EGL display.
            return DirectContext.makeGLWithResolver(name ->
                    name.startsWith("gl") && !name.startsWith("glX") ? hostGl.applyAsLong(name) : 0);
        } catch (LinkageError mismatch) {
            throw new IllegalStateException("Minecraft OpenGL requires the matching AtomLib Skija Java and native libraries", mismatch);
        }
    }

    static DirectContext makeWindowsContext(long module, long getString, long bindFramebuffer) {
        return DirectContext.makeGLWithWglResolver(module, getString, bindFramebuffer);
    }

    private static void checkAddress(String name, long resolved, long current) {
        if (resolved == 0 || resolved != current) {
            throw new IllegalStateException("LWJGL did not resolve " + name
                    + " to the current GL context's function address");
        }
    }
}
