// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import io.github.humbleui.skija.BackendRenderTarget;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.Surface;
import java.util.ArrayList;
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
    private ArrayList<DeferredImage> pendingImages;
    // Non-owning, one-entry cache. The layer owns its view. A null deferred image tracks submission only.
    private GlLayerStorage lastLayer;
    private Image lastLayerImage;
    private boolean valid=true;
    private boolean recording;
    private int colorTexture;

    void setDestination(int texture, boolean recording) {
        colorTexture = texture;
        this.recording = recording;
    }

    void requireLayerDestination(int sourceTexture) {
        requireActive();
        if (recording) throw new IllegalStateException("Cannot borrow a layer for detached recording");
        if (sourceTexture != 0 && sourceTexture == colorTexture) throw new IllegalStateException("Layer feedback loop");
    }

    private record DeferredImage(Image image, Runnable onSubmit) {}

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
    void releaseAfterSubmit(Image image, Runnable onSubmit) {
        requireActive();
        if (pendingImages == null) pendingImages = new ArrayList<>();
        pendingImages.add(new DeferredImage(image, onSubmit));
    }

    Image borrowLayer(GlLayerStorage layer, SkijaRenderBridge.TextureResources resources) {
        requireActive();
        if (lastLayer != layer) {
            lastLayerImage = layer.borrow(resources, this);
            lastLayer = layer;
        }
        return lastLayerImage;
    }

    int pendingImageCount() { return pendingImages == null ? 0 : pendingImages.size(); }

    boolean hasPendingImages() { return pendingImages != null; }

    void releasePendingImages(Throwable submitFailure) {
        if (pendingImages == null) return;
        Throwable failure = submitFailure;
        for (var pending : pendingImages) {
            try (var image = pending.image()) {
                if (submitFailure == null) pending.onSubmit().run();
            } catch (RuntimeException | Error e) {
                if (failure == null) failure = e;
                else if (failure != e) failure.addSuppressed(e);
            }
        }
        pendingImages = null;
        if (submitFailure == null) {
            if (failure instanceof RuntimeException e) throw e;
            if (failure instanceof Error e) throw e;
        }
    }

    void invalidate() {
        valid = false;
        lastLayer = null;
        lastLayerImage = null;
    }
}
