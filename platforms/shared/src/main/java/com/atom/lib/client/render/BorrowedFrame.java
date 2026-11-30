// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import io.github.humbleui.skija.BackendRenderTarget;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.Surface;
import java.util.function.BooleanSupplier;

/**
 * Synchronous borrowed native handles, valid only in the bridge callback.
 * Never close, retain, abandon or reconfigure these objects. The bridge owns
 * their lifecycle. Images explicitly made from the Surface are caller-owned.
 */
public final class BorrowedFrame {
    private final Thread thread=Thread.currentThread();
    private final BooleanSupplier currentDevice;
    private final DirectContext context;
    private final BackendRenderTarget backend;
    private final Surface surface;
    private boolean valid=true;

    BorrowedFrame(DirectContext context,BackendRenderTarget backend,Surface surface) {
        this(context, backend, surface, glContext());
    }

    BorrowedFrame(DirectContext context, BackendRenderTarget backend, Surface surface, BooleanSupplier currentDevice) {
        this.context=context;this.backend=backend;this.surface=surface;
        this.currentDevice = currentDevice;
    }

    private static BooleanSupplier glContext() {
        long window = GlContext.current();
        var capabilities = org.lwjgl.opengl.GL.getCapabilities();
        return () -> GlContext.current() == window
                && org.lwjgl.opengl.GL.getCapabilities() == capabilities;
    }
    public DirectContext context() { requireActive();return context; }
    /** Null for a surface whose backing target is owned internally by Skija. */
    public BackendRenderTarget backendRenderTarget() { requireActive();return backend; }
    public Surface surface() { requireActive();return surface; }
    private void requireActive() {
        if(Thread.currentThread()!=thread) throw new IllegalStateException("Borrowed frame belongs to its render thread");
        if(!valid) throw new IllegalStateException("Borrowed frame callback has ended");
        if (!currentDevice.getAsBoolean()) throw new IllegalStateException("Borrowed frame belongs to another render device");
    }
    void invalidate() { valid=false; }
}
