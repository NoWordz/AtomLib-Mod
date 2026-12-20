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
import org.lwjgl.system.windows.WindowsLibrary;

import java.io.IOException;
import java.nio.file.Path;
import java.util.function.ToLongFunction;

import static org.lwjgl.system.JNI.invokePP;
import static org.lwjgl.system.JNI.invokePPP;
import static org.lwjgl.system.MemoryUtil.memAddress;

final class SkijaGlEntrypoints {
    // Darwin's public dlfcn.h; LWJGL exposes this constant on Linux only.
    private static final int DARWIN_RTLD_NOLOAD = 0x10;
    private static volatile boolean bound;

    private static native long _nMakeGLWithResolver(ToLongFunction<String> resolver);
    private static native long _nMakeGLWithWindowsModule(long module, long getString, long bindFramebuffer);

    private SkijaGlEntrypoints() {}

    static boolean enabled() {
        return true;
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
        if (path == null) {
            bindPreloaded();
        } else {
            // The JVM owns this file. Borrow its address table while registering the methods.
            try (var library = org.lwjgl.system.Library.loadNative(SkijaGlEntrypoints.class, "skija", path.toString())) {
                register(library::getFunctionAddress);
            }
        }
        bound = true;
    }

    private static void bindPreloaded() {
        String configured = System.getProperty("skija.library.path");
        if (configured == null) {
            throw new UnsatisfiedLinkError("Skija was already loaded without an explicit native path for the Minecraft GL resolver");
        }
        String path;
        try {
            path = Path.of(configured, System.mapLibraryName("skija")).toRealPath().toString();
        } catch (IOException failure) {
            var missing = new UnsatisfiedLinkError("Cannot resolve the preloaded Skija native in " + configured);
            missing.initCause(failure);
            throw missing;
        }
        switch (Platform.get()) {
            case WINDOWS -> {
                // LWJGL 3.4 changed the WinBase wrapper signatures; use the stable Win32 ABI.
                try (var kernel = new WindowsLibrary("kernel32.dll"); var stack = MemoryStack.stackPush()) {
                    long getModule = kernel.getFunctionAddress("GetModuleHandleW");
                    long getSymbol = kernel.getFunctionAddress("GetProcAddress");
                    if (getModule == 0 || getSymbol == 0) {
                        throw new UnsatisfiedLinkError("Windows module lookup functions are unavailable");
                    }
                    long module = requireLoaded(invokePP(memAddress(stack.UTF16(path)), getModule), path);
                    register(symbol -> invokePPP(module, memAddress(stack.ASCII(symbol)), getSymbol));
                }
            }
            case MACOSX -> {
                int flags = org.lwjgl.system.macosx.DynamicLinkLoader.RTLD_LAZY | DARWIN_RTLD_NOLOAD;
                long module = requireLoaded(org.lwjgl.system.macosx.DynamicLinkLoader.dlopen(path, flags), path);
                try {
                    register(symbol -> org.lwjgl.system.macosx.DynamicLinkLoader.dlsym(module, symbol));
                } finally {
                    org.lwjgl.system.macosx.DynamicLinkLoader.dlclose(module);
                }
            }
            case LINUX -> {
                int flags = org.lwjgl.system.linux.DynamicLinkLoader.RTLD_LAZY
                        | org.lwjgl.system.linux.DynamicLinkLoader.RTLD_NOLOAD;
                long module = requireLoaded(org.lwjgl.system.linux.DynamicLinkLoader.dlopen(path, flags), path);
                try {
                    register(symbol -> org.lwjgl.system.linux.DynamicLinkLoader.dlsym(module, symbol));
                } finally {
                    org.lwjgl.system.linux.DynamicLinkLoader.dlclose(module);
                }
            }
            default -> throw new UnsatisfiedLinkError("Cannot inspect a preloaded Skija native on " + Platform.get());
        }
    }

    private static long requireLoaded(long module, String path) {
        if (module == 0) throw new UnsatisfiedLinkError("Configured Skija native is not loaded: " + path);
        return module;
    }

    private static void register(ToLongFunction<String> symbols) {
        try (var stack = MemoryStack.stackPush()) {
            boolean windows = Platform.get() == Platform.WINDOWS;
            long resolver = symbols.applyAsLong("Java_io_github_humbleui_skija_DirectContext__1nMakeGLWithResolver");
            if (resolver == 0) throw new UnsatisfiedLinkError("Loaded Skija does not export the Minecraft GL resolver");

            var methods = JNINativeMethod.malloc(windows ? 2 : 1, stack);
            methods.get(0).set(stack.UTF8("_nMakeGLWithResolver"),
                    stack.UTF8("(Ljava/util/function/ToLongFunction;)J"), resolver);
            if (windows) {
                long wgl = symbols.applyAsLong("Java_io_github_humbleui_skija_DirectContext__1nMakeGLWithWindowsModule");
                if (wgl == 0) throw new UnsatisfiedLinkError("Loaded Skija does not export the Windows GL resolver");
                methods.get(1).set(stack.UTF8("_nMakeGLWithWindowsModule"), stack.UTF8("(JJJ)J"), wgl);
            }
            if (JNINativeInterface.RegisterNatives(SkijaGlEntrypoints.class, methods) != JNINativeInterface.JNI_OK) {
                throw new LinkageError("Unable to bind the Skija LWJGL resolver");
            }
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
