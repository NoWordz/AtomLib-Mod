// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import io.github.humbleui.skija.DirectContext;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.Platform;

import java.lang.reflect.InvocationTargetException;
import java.util.function.ToLongFunction;

import static org.lwjgl.opengl.GL11C.*;

final class MinecraftGlResolver {
    static final boolean ENABLED = Boolean.getBoolean("atomlib.skija.useMinecraftGl");
    static final System.Logger LOGGER = System.getLogger("atomlib.render");

    private MinecraftGlResolver() {}

    static DirectContext makeContext(GLCapabilities capabilities, ToLongFunction<String> testResolver) {
        if (Platform.get() != Platform.WINDOWS || Platform.getArchitecture() != Platform.Architecture.X64) {
            throw new IllegalStateException("The Skija Minecraft GL experiment requires Windows x64");
        }
        var provider = GL.getFunctionProvider();
        ToLongFunction<String> resolve = testResolver != null ? testResolver : provider::getFunctionAddress;
        ToLongFunction<String> checked = name -> {
            long address = resolve.applyAsLong(name);
            switch (name) {
                case "glGetString" -> checkAddress(name, address, capabilities.glGetString);
                case "glBindFramebuffer" -> checkAddress(name, address, capabilities.glBindFramebuffer);
                default -> { }
            }
            return address;
        };

        try {
            // Other builds compile against the published Skija Java API.
            var entry = DirectContext.class.getMethod("makeGLWithResolver", ToLongFunction.class);
            return (DirectContext) entry.invoke(null, checked);
        } catch (InvocationTargetException failure) {
            Throwable cause = failure.getCause();
            if (cause instanceof RuntimeException exception) throw exception;
            if (cause instanceof LinkageError mismatch) {
                throw new IllegalStateException("Skija Minecraft GL requires the experiment's matching Windows x64 DLL", mismatch);
            }
            if (cause instanceof Error error) throw error;
            throw new IllegalStateException("Skija Minecraft GL context creation failed", cause);
        } catch (ReflectiveOperationException mismatch) {
            throw new IllegalStateException("Skija Minecraft GL requires the experiment's patched Java library", mismatch);
        }

    }

    static void logCreatedContext(long window) {
        LOGGER.log(System.Logger.Level.INFO,
                "Created Skija Minecraft GL context via LWJGL (window={0}, renderer={1}, vendor={2}, version={3})",
                Long.toHexString(window), glGetString(GL_RENDERER), glGetString(GL_VENDOR), glGetString(GL_VERSION));
    }

    private static void checkAddress(String name, long resolved, long current) {
        if (resolved != 0 && resolved != current) {
            throw new IllegalStateException("LWJGL did not resolve " + name
                    + " to the current GL context's function address");
        }
    }
}
