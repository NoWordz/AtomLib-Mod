// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Picture;
import io.github.humbleui.skija.PictureRecorder;
import io.github.humbleui.types.Rect;
import java.util.Objects;
import java.util.function.BiConsumer;

/**
 * Opt-in cache for a fixed-size, pure foreground, owned by one render thread.
 * S must be an immutable value whose equals includes every raster input (including resource
 * versions and scale). Do not mutate a previously supplied value or its nested collections.
 * The fixed painter must only issue local, replayable Canvas commands using that value.
 * Never put UI traversal, event delivery, animation updates or borrowed frame resources in it.
 *
 * <p>Call prepare outside drawing, then drawInto inside a live destination frame.
 * A miss temporarily owns one Skia picture until presentation, replacement, invalidation or
 * close. This permits eviction between preparation and presentation without calling the painter
 * twice. The host GPU budget covers the raster layer, not these temporary commands.</p>
 */
public final class PaintCache<S> implements AutoCloseable {
    /** LAYER samples GPU storage, REPLAY draws pending commands after eviction, DIRECT paints uncached. */
    public enum Path { LAYER, REPLAY, DIRECT }

    private final Thread owner = Thread.currentThread();
    private final GpuLayer layer;
    private final Rect bounds;
    private final BiConsumer<Canvas, S> painter;
    private S published;
    private long revision;
    private Picture pending;

    PaintCache(GpuLayer layer, int width, int height, BiConsumer<Canvas, S> painter) {
        this.layer = layer;
        this.bounds = Rect.makeWH(width, height);
        this.painter = Objects.requireNonNull(painter, "painter");
    }

    /** The only operation that opts a snapshot into caching. Unavailable storage never runs the painter. */
    public LayerUpdate prepare(S snapshot) {
        return prepare(snapshot, null);
    }

    LayerUpdate prepare(S snapshot, PagePhase phase) {
        Objects.requireNonNull(snapshot, "snapshot");
        SkijaRenderBridge.assertOutsideSkijaPass();
        layer.host.capabilities();
        boolean changed = !snapshot.equals(published);
        if (changed) {
            discardPending();
            revision++;
        }
        try {
            var update = layer.update(revision, canvas -> {
                if (pending == null) {
                    try (var recorder = new PictureRecorder()) {
                        painter.accept(recorder.beginRecording(bounds), snapshot);
                        pending = recorder.finishRecordingAsPicture();
                        layer.host.pendingPaints.add(this);
                    }
                }
                canvas.drawPicture(pending);
            }, phase);
            published = update.status() == LayerUpdate.Status.UNAVAILABLE ? null : snapshot;
            if (published == null) discardPending();
            return update;
        } catch (RuntimeException | Error failure) {
            published = null;
            discardPending();
            throw failure;
        }
    }

    /**
     * Draw exactly one foreground in the frame's current transform and clip.
     * Missing, mismatched or unavailable preparations paint directly and never populate the cache.
     * A real submission failure propagates without a second write to the destination.
     */
    public Path drawInto(BorrowedFrame frame, S snapshot, float x, float y) {
        return drawInto(frame, snapshot, x, y, null);
    }

    Path drawInto(BorrowedFrame frame, S snapshot, float x, float y, PagePhase phase) {
        Objects.requireNonNull(snapshot, "snapshot");
        if (!Float.isFinite(x) || !Float.isFinite(y)) throw new IllegalArgumentException("Invalid position");
        frame.requireLayerDestination(0);
        boolean ready = layer.isReady(revision);
        boolean matches = snapshot.equals(published);
        if (matches && ready) {
            try {
                layer.drawInto(frame, x, y, 1, phase);
                return Path.LAYER;
            } finally {
                discardPending();
            }
        }
        Canvas c = frame.surface().getCanvas();
        int saved = c.save();
        try {
            c.translate(x, y);
            c.clipRect(bounds);
            // Preserve transparent-group semantics, even for a local clear or a destination-dependent blend.
            c.saveLayerAlpha(bounds, 255);
            if (matches && pending != null) {
                try {
                    c.drawPicture(pending);
                    return Path.REPLAY;
                } finally {
                    discardPending();
                }
            }
            painter.accept(c, snapshot);
            return Path.DIRECT;
        } finally {
            c.restoreToCount(saved);
        }
    }

    void pageBudgetMiss() {
        LayerDiagnostics.emit(layer, "unavailable", "page budget", revision, 0);
    }

    void discardPending() {
        if (pending != null) {
            layer.host.pendingPaints.remove(this);
            pending.close();
            pending = null;
        }
    }

    public void invalidate() {
        layer.invalidate();
        published = null;
        discardPending();
    }

    @Override public void close() {
        // After eviction the layer owns no texture, but the pending picture is still thread-bound.
        if (Thread.currentThread() != owner) throw new IllegalStateException("Wrong paint cache thread");
        layer.close();
        published = null;
        discardPending();
    }
}
