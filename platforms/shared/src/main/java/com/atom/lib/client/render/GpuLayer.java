// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.Surface;
import java.util.Objects;
import java.util.function.Consumer;
import static com.atom.lib.client.render.RenderCapabilities.Device;

/** A fixed-size, premultiplied foreground. Change the revision whenever any raster input changes. */
public final class GpuLayer implements AutoCloseable {
    final RenderHost host;
    final String label;
    final long bytes;
    private final int width, height;
    private GlLayerStorage gl;
    private VulkanLayerDevice vulkan;
    private Surface surface;
    private Image snapshot;
    private boolean closed, published;
    private long revision, generation;
    private String miss = "cold";

    GpuLayer(RenderHost host, String label, int width, int height) {
        if (label == null || label.isBlank() || width <= 0 || height <= 0 || (long)width * height > Long.MAX_VALUE/4)
            throw new IllegalArgumentException("Invalid GPU layer label or size");
        this.host = host;
        this.label = label;
        this.width = width;
        this.height = height;
        bytes = (long)width * height * 4;
    }

    FramebufferTarget glTarget() { return gl.target; }
    boolean canRetire() { return gl == null || gl.idle(); }

    private RenderCapabilities check() {
        if (closed) throw new IllegalStateException("Closed GPU layer: " + label);
        var caps = host.capabilities();
        if (gl != null && caps.device() != Device.OPENGL || vulkan != null && caps.device() != Device.VULKAN)
            throw new IllegalStateException("Layer device changed: " + label);
        if (vulkan != null) vulkan.checkLayerDevice();
        return caps;
    }

    private boolean current() { return published && generation == host.bridge.resourceGeneration(); }

    /**
     * Read-only check immediately before drawInto, including inside a destination painter.
     * A later update may have evicted this layer. This method neither pins it nor refreshes its LRU order.
     */
    public boolean isReady(long contentRevision) {
        check();
        return current() && revision == contentRevision;
    }

    /** Outside a paint pass. On a miss the whole transparent local canvas must be repainted. */
    public LayerUpdate update(long contentRevision, Consumer<Canvas> paint) {
        return update(contentRevision, paint, null);
    }

    LayerUpdate update(long contentRevision, Consumer<Canvas> paint, PagePhase phase) {
        Objects.requireNonNull(paint);
        SkijaRenderBridge.assertOutsideSkijaPass();
        var caps = check();
        if (current() && revision == contentRevision) {
            host.cache.touch(this);
            LayerDiagnostics.emit(this, "reuse", "unchanged", revision, 0);
            return LayerUpdate.HIT;
        }
        String reason = published ? (current() ? "revision" : "reload") : miss;
        published = false;
        miss = "retry";
        if (!caps.gpuCache()) return unavailable(contentRevision, "device unavailable");
        if (gl != null) gl.beforeWrite(host.bridge);
        if (!canRetire()) return unavailable(contentRevision, "texture still borrowed");
        if (gl == null && vulkan == null) {
            if (!host.cache.reserve(this)) return unavailable(contentRevision, "layer budget exhausted");
            try {
                if (caps.device() == Device.OPENGL) {
                    gl = host.bridge.withContext(context -> GlLayerStorage.allocate(width, height));
                    if (gl == null) return unavailable(contentRevision, "GL layer allocation unavailable");
                } else {
                    var device = host.vulkan();
                    device.beforeHostWork();
                    try {
                        surface = device.allocateLayerSurface(width, height);
                        if (surface == null) return unavailable(contentRevision, "Vulkan layer allocation returned no surface");
                    } catch (IllegalArgumentException failure) {
                        return unavailable(contentRevision, "Vulkan layer allocation failed: " + failure.getMessage());
                    }
                    vulkan = device;
                }
                LayerDiagnostics.emit(this, "allocate", reason, contentRevision, bytes);
            } finally {
                if (gl == null && vulkan == null) host.cache.release(this);
            }
        }
        host.cache.touch(this);
        generation = host.bridge.resourceGeneration();
        long previous = phase == null ? 0 : phase.regionNanos;
        long start = phase == null ? 0 : System.nanoTime();
        try {
            if (gl != null) {
                host.bridge.drawHostFrame(host, label, gl.target, contentRevision, (canvas, frame) -> {
                    canvas.clear(0);
                    paint.accept(canvas);
                });
            } else {
                // Finish pending GUI samples before overwriting. Drop the snapshot before painting to avoid COW.
                vulkan.beforeHostWork();
                if (snapshot != null) { snapshot.close(); snapshot = null; }
                vulkan.paintLayer(surface, paint);
                snapshot = Objects.requireNonNull(surface.makeImageSnapshot());
            }
        } catch (RuntimeException | Error failure) {
            LayerDiagnostics.emit(this, "failure", failure.getClass().getName(), contentRevision, 0);
            throw failure;
        } finally {
            if (phase != null) phase.rasterNanos += (System.nanoTime() - start) - (phase.regionNanos - previous);
        }
        revision = contentRevision;
        published = true;
        LayerDiagnostics.emit(this, "redraw", reason, revision, 0);
        return LayerUpdate.DRAW;
    }

    private LayerUpdate unavailable(long revision, String reason) {
        LayerDiagnostics.emit(this, "unavailable", reason, revision, 0);
        return LayerUpdate.unavailable(reason);
    }

    /** Compose using the live frame's matrix and clip. Never records external borrowed textures into pictures. */
    public void drawInto(BorrowedFrame frame, float x, float y, float opacity) {
        drawInto(frame, x, y, opacity, null);
    }

    void drawInto(BorrowedFrame frame, float x, float y, float opacity, PagePhase phase) {
        check();
        requireOpacity(opacity);
        if (!Float.isFinite(x) || !Float.isFinite(y)) throw new IllegalArgumentException("Invalid layer position");
        if (!current()) throw new IllegalStateException("No current publication for " + label);
        frame.requireLayerDestination(gl == null ? 0 : gl.target.colorTexture());
        if (gl != null) {
            host.bridge.withTextureResources(frame, resources -> {
                var canvas = frame.surface().getCanvas();
                Image image;
                long start = phase == null ? 0 : System.nanoTime();
                try {
                    image = frame.borrowLayer(gl, resources);
                } finally {
                    if (phase != null) phase.borrowNanos += System.nanoTime() - start;
                }
                draw(canvas, image, x, y, opacity);
                return null;
            });
        } else {
            if (vulkan.layerContext() != frame.context()) throw new IllegalStateException("Different Vulkan device");
            draw(frame.surface().getCanvas(), snapshot, x, y, opacity);
        }
        host.cache.touch(this);
    }

    private static void draw(Canvas canvas, Image image, float x, float y, float opacity) {
        if (opacity == 1) canvas.drawImage(image, x, y);
        else try (var paint = new Paint().setAlphaf(opacity)) { canvas.drawImage(image, x, y, paint); }
    }

    private static void requireOpacity(float opacity) {
        if (!(opacity >= 0 && opacity <= 1)) throw new IllegalArgumentException("Opacity must be in [0,1]");
    }

    /** Physical top-left integer bounds, one-to-one. Composites independent premultiplied ink only. */
    public LayerPresentation compositeGl(FramebufferTarget destination, com.atom.lib.geometry.Rect bounds, float opacity) {
        SkijaRenderBridge.assertOutsideSkijaPass();
        var caps = check();
        requireOpacity(opacity);
        Objects.requireNonNull(destination);
        if (bounds.width() != width || bounds.height() != height || bounds.x() != Math.rint(bounds.x())
                || bounds.y() != Math.rint(bounds.y())) throw new IllegalArgumentException("Expected 1:1 integer layer bounds");
        if (!caps.compositeGl()) return LayerPresentation.skipped("GL composition unavailable");
        if (!current()) return LayerPresentation.skipped("No current layer publication");
        if (destination.colorTexture() == gl.target.colorTexture() || destination.framebuffer() == gl.target.framebuffer())
            throw new IllegalArgumentException("Layer feedback loop");
        var result = host.bridge.compositor().draw(gl.target, destination, bounds, opacity);
        if (result.status() == LayerPresentation.Status.DRAWN) host.cache.touch(this);
        LayerDiagnostics.emit(this, "composite", result.reason(), revision, 0);
        return result;
    }

    public void invalidate() {
        SkijaRenderBridge.assertOutsideSkijaPass();
        check();
        published = false;
        miss = "invalidated";
    }

    void retire(String reason) {
        published = false;
        miss = reason;
        if (gl != null) {
            gl.dispose(host.bridge);
            gl = null;
        } else if (vulkan != null) {
            vulkan.beforeHostWork();
            try (var oldSurface = surface; var oldSnapshot = snapshot) {
                snapshot = null;
                surface = null;
                vulkan = null;
            }
        } else return;
        host.cache.release(this);
        LayerDiagnostics.emit(this, "release", reason, revision, -bytes);
    }

    @Override public void close() {
        if (closed) return;
        SkijaRenderBridge.assertOutsideSkijaPass();
        if (gl != null || vulkan != null) {
            check();
            retire("layer close");
        }
        closed = true;
    }
}
