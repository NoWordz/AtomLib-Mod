// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.natives.ClientNatives;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.impl.Stats;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.Platform;
import org.lwjgl.system.SharedLibrary;
import org.lwjgl.system.jni.JNINativeInterface;
import org.lwjgl.system.jni.JNINativeMethod;

import java.nio.file.Path;
import java.util.function.ToLongFunction;

final class SkijaGlEntrypoints {
    private static volatile boolean bound;

    private static native long _nMakeGLWithResolver(ToLongFunction<String> resolver);
    private static native long _nMakeGLWithWindowsModule(long module, long getString, long bindFramebuffer);

    private SkijaGlEntrypoints() {}

    static boolean enabled() {
        return Boolean.parseBoolean(System.getProperty("atomlib.skija.useMinecraftGl", "true"));
    }

    static DirectContext makeContext(GLCapabilities capabilities, ToLongFunction<String> resolver) {
        try {
            if (!bound) bind();
            if (resolver == null) {
                var provider = GL.getFunctionProvider();
                // Only the stock LWJGL provider for opengl32 uses this native shortcut.
                if (Platform.get() == Platform.WINDOWS && provider instanceof SharedLibrary library
                        && provider.getClass().getName().equals("org.lwjgl.opengl.GL$1")) {
                    String name = library.getName();
                    if ("opengl32.dll".equalsIgnoreCase(name) || "opengl32".equalsIgnoreCase(name)) {
                        var context = makeWindowsContext(
                                library.address(), capabilities.glGetString, capabilities.glBindFramebuffer);
                        if (context != null) return context;
                    }
                }
                checkAddress("glGetString", provider.getFunctionAddress("glGetString"), capabilities.glGetString);
                checkAddress("glBindFramebuffer", provider.getFunctionAddress("glBindFramebuffer"), capabilities.glBindFramebuffer);
                resolver = provider::getFunctionAddress;
            }
            var hostGl = resolver;
            // A GLX provider can return non-callable stubs for EGL queries.
            // The bridge borrows OpenGL from LWJGL, without borrowing an EGL display.
            Stats.onNativeCall();
            long address = _nMakeGLWithResolver(name ->
                    name.startsWith("gl") && !name.startsWith("glX") ? hostGl.applyAsLong(name) : 0);
            if (address == 0) throw new IllegalStateException("Skija rejected the host GL interface");
            return new DirectContext(address);
        } catch (LinkageError mismatch) {
            throw new IllegalStateException("Minecraft OpenGL requires the matching AtomLib Skija Java and native libraries", mismatch);
        }
    }

    private static synchronized void bind() {
        if (bound) return;
        Path path = ClientNatives.skijaLibrary();
        if (path == null) throw new UnsatisfiedLinkError("Skija host supplied no path for the LWJGL resolver");

        // The JVM already owns this library through Skija's Library.load().
        // Open its symbol table long enough to bind the two AtomLib methods.
        try (var library = org.lwjgl.system.Library.loadNative(SkijaGlEntrypoints.class, "skija", path.toString());
             var stack = MemoryStack.stackPush()) {
            boolean windows = Platform.get() == Platform.WINDOWS;
            long resolver = library.getFunctionAddress("Java_io_github_humbleui_skija_DirectContext__1nMakeGLWithResolver");
            if (resolver == 0) throw new UnsatisfiedLinkError("Skija host supplied no export for the LWJGL resolver");

            var methods = JNINativeMethod.malloc(windows ? 2 : 1, stack);
            methods.get(0).set(stack.UTF8("_nMakeGLWithResolver"),
                    stack.UTF8("(Ljava/util/function/ToLongFunction;)J"), resolver);
            if (windows) {
                long wgl = library.getFunctionAddress("Java_io_github_humbleui_skija_DirectContext__1nMakeGLWithWindowsModule");
                if (wgl == 0) throw new UnsatisfiedLinkError("Skija host supplied no export for the LWJGL resolver");
                methods.get(1).set(stack.UTF8("_nMakeGLWithWindowsModule"), stack.UTF8("(JJJ)J"), wgl);
            }
            if (JNINativeInterface.RegisterNatives(SkijaGlEntrypoints.class, methods) != JNINativeInterface.JNI_OK) {
                throw new LinkageError("Unable to bind the Skija LWJGL resolver");
            }
            bound = true;
        }
    }

    static DirectContext makeWindowsContext(long module, long getString, long bindFramebuffer) {
        if (!bound) bind();
        Stats.onNativeCall();
        long address = _nMakeGLWithWindowsModule(module, getString, bindFramebuffer);
        return address == 0 ? null : new DirectContext(address);
    }

    private static void checkAddress(String name, long resolved, long current) {
        if (resolved == 0 || resolved != current) {
            throw new IllegalStateException("LWJGL did not resolve " + name
                    + " to the current GL context's function address");
        }
    }
}
