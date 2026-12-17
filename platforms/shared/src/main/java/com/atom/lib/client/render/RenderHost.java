// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import io.github.humbleui.skija.Canvas;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

/** Render-thread lease on the platform device. Closing this lease never closes another host or the device. */
public final class RenderHost implements AutoCloseable {
    final SkijaRenderBridge bridge;
    final String modId;
    final GpuLayerCache cache;
    final Set<PageRenderer> pages = new HashSet<>();
    final Set<PaintCache<?>> pendingPaints = new HashSet<>();
    private final Supplier<VulkanLayerDevice> vulkan;
    private final Supplier<RenderCapabilities> capabilities;
    private final Supplier<FramebufferTarget> main;
    private boolean closed;

    RenderHost(SkijaRenderBridge bridge, String modId, long maxLayerBytes,
               Supplier<RenderCapabilities> capabilities, Supplier<FramebufferTarget> main, Supplier<VulkanLayerDevice> vulkan) {
        if (modId == null || modId.isBlank() || maxLayerBytes < 0) throw new IllegalArgumentException("Invalid host or budget");
        this.bridge = bridge;
        this.modId = modId;
        cache = new GpuLayerCache(maxLayerBytes);
        this.vulkan = vulkan;
        this.capabilities = capabilities;
        this.main = main;
    }

    public RenderCapabilities capabilities() {
        if (closed) throw new IllegalStateException("Render host closed: " + modId);
        bridge.checkHost();
        return capabilities.get();
    }

    /** Create an independent retained page. The caller or this host closes it on the render thread. */
    public PageRenderer createPageRenderer(String label) {
        capabilities();
        SkijaRenderBridge.assertOutsideSkijaPass();
        var page = new PageRenderer(this, label);
        pages.add(page);
        return page;
    }

    /** Allocate storage lazily. Budget covers owned base RGBA8 pixels, excluding opaque driver/Skia overhead. */
    public GpuLayer createLayer(String label, int pixelWidth, int pixelHeight) {
        capabilities();
        SkijaRenderBridge.assertOutsideSkijaPass();
        return new GpuLayer(this, label, pixelWidth, pixelHeight);
    }

    /** A pure painter plus explicit immutable input snapshots. See {@link PaintCache}. */
    public <S> PaintCache<S> createPaintCache(String label, int pixelWidth, int pixelHeight,
                                               BiConsumer<Canvas, S> painter) {
        return new PaintCache<>(createLayer(label, pixelWidth, pixelHeight), pixelWidth, pixelHeight, painter);
    }

    void discardPendingPaints() {
        for (var paint : java.util.List.copyOf(pendingPaints)) paint.discardPending();
    }

    VulkanLayerDevice vulkan() { return vulkan.get(); }

    /** Flush pending vanilla batches first. On modern GUI platforms use GuiTextureLayer at its reserved depth. */
    public void drawMain(BorrowedFramePainter painter) {
        Objects.requireNonNull(painter);
        SkijaRenderBridge.assertOutsideSkijaPass();
        if (!capabilities().directMain()) throw new IllegalStateException("Direct main drawing unavailable for " + modId);
        var target = main.get();
        if (target != null) bridge.drawHostFrame(this, null, target, 0, painter);
    }

    /**
     * Present already prepared pages in order in one direct main pass. Flush vanilla first.
     * Use only for consecutive pages with no intervening target, GL state or vanilla changes.
     * A painter failure stops the batch and propagates. Earlier draws are not rolled back.
     */
    public void drawPages(PageRenderer... ordered) {
        SkijaRenderBridge.assertOutsideSkijaPass();
        capabilities();
        if (ordered.length == 0) return;
        // Callbacks may mutate the caller's array. Validate the exact sequence we will draw.
        var batch = ordered.clone();
        for (var page : batch) {
            if (!pages.contains(page)) throw new IllegalArgumentException("Expected a live page of " + modId);
            page.frame();
        }
        drawMain((canvas, frame) -> {
            for (var page : batch) page.drawInto(frame);
        });
    }

    /** Synchronously borrow a complete bottom-left GL RGBA8 target. Release before replacing its attachments. */
    public void drawGlTarget(FramebufferTarget target, long generation, BorrowedFramePainter painter) {
        requireGl();
        Objects.requireNonNull(target);
        Objects.requireNonNull(painter);
        if (generation < 0) throw new IllegalArgumentException("Negative target generation");
        bridge.drawExternal(this, target, generation, painter);
    }

    /** An out-of-date release is harmless. The host remains responsible for GL object deletion. */
    public void releaseGlTarget(Object identity, long generation) {
        requireGl();
        if (generation < 0) throw new IllegalArgumentException("Negative target generation");
        bridge.releaseExternal(this, Objects.requireNonNull(identity), generation);
    }

    private void requireGl() {
        SkijaRenderBridge.assertOutsideSkijaPass();
        if (!capabilities().glTarget()) throw new UnsupportedOperationException("GL target unavailable for " + modId);
    }

    @Override public void close() {
        if (closed) return;
        bridge.checkHost();
        SkijaRenderBridge.assertOutsideSkijaPass();
        for (var page : java.util.List.copyOf(pages)) page.close();
        discardPendingPaints();
        cache.clear();
        bridge.removeHost(this);
        closed = true;
    }
}
