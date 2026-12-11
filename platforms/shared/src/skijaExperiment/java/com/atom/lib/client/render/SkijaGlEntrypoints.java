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

    static DirectContext makeContext(GLCapabilities capabilities, ToLongFunction<String> resolver) {
        if (Platform.get() != Platform.WINDOWS || Platform.getArchitecture() != Platform.Architecture.X64) {
            throw new IllegalStateException("The Skija Minecraft GL experiment requires Windows x64");
        }
        try {
            if (resolver == null) {
                var provider = GL.getFunctionProvider();
                // Only the stock LWJGL provider for opengl32 uses this native shortcut.
                if (provider instanceof SharedLibrary library
                        && provider.getClass().getName().equals("org.lwjgl.opengl.GL$1")) {
                    String name = library.getName();
                    if ("opengl32.dll".equalsIgnoreCase(name) || "opengl32".equalsIgnoreCase(name)) {
                        var context = DirectContext.makeGLWithWglResolver(
                                library.address(), capabilities.glGetString, capabilities.glBindFramebuffer);
                        if (context != null) return context;
                    }
                }
                checkAddress("glGetString", provider.getFunctionAddress("glGetString"), capabilities.glGetString);
                checkAddress("glBindFramebuffer", provider.getFunctionAddress("glBindFramebuffer"), capabilities.glBindFramebuffer);
                resolver = provider::getFunctionAddress;
            }
            return DirectContext.makeGLWithResolver(resolver);
        } catch (LinkageError mismatch) {
            throw new IllegalStateException("Skija Minecraft GL requires the experiment's matching Java library and Windows x64 DLL", mismatch);
        }
    }

    private static void checkAddress(String name, long resolved, long current) {
        if (resolved == 0 || resolved != current) {
            throw new IllegalStateException("LWJGL did not resolve " + name
                    + " to the current GL context's function address");
        }
    }
}
