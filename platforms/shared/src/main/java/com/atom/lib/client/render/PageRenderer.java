// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.geometry.Rect;
import com.atom.lib.geometry.Viewport;
import com.atom.lib.layout.LayoutSnapshot;
import com.atom.lib.layout.NodeId;
import com.atom.lib.layout.LayoutTree;
import com.atom.lib.layout.PresentationFrame;
import com.atom.lib.layout.internal.YogaLayoutEngine;
import io.github.humbleui.skija.Canvas;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Set;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * One render-thread page on an existing host. Prepare outside drawing and present in a physical
 * pixel destination. The caller controls batch boundaries, background clearing and input delivery.
 * The prepared frame and callbacks live until the next preparation or close.
 */
public final class PageRenderer implements AutoCloseable {
    private final RenderHost host;
    private final String label;
    private final YogaLayoutEngine engine;
    private final Set<Region<?>> retained = new HashSet<>();
    private Plan prepared;
    private boolean busy, closed;
    // Synchronous callbacks only. Never store an event in a retained plan, snapshot or picture.
    private PagePhase activePhase;

    PageRenderer(RenderHost host, String label) {
        if (label == null || label.isBlank()) throw new IllegalArgumentException("Empty page label");
        this.host = host;
        this.label = label;
        engine = new YogaLayoutEngine(YogaLayoutEngine.Precision.FRACTIONAL);
    }

    @FunctionalInterface
    public interface RegionPainter<S> {
        /** Local logical bounds start at (0,0). Only issue replayable paint commands. */
        void paint(Canvas canvas, Rect bounds, S snapshot);
    }

    // Integer placement is deliberately excluded. Moving the same ink by a whole number of physical
    // pixels needs no rerasterization. Density, fractional phase and local visibility are part of the key.
    private record Ink<S>(S snapshot, Rect bounds, float scale, float dx, float dy) {}

    /** Stable identity, scoped to this page. Native storage is owned by the page, not by the caller. */
    public static final class Region<S> {
        private final PageRenderer page;
        private final NodeId id;
        private final RegionPainter<S> painter;
        private PaintCache<Ink<S>> cache;
        private int width, height;
        private boolean resident;

        private Region(PageRenderer page, NodeId id, RegionPainter<S> painter) {
            this.page = page;
            this.id = Objects.requireNonNull(id, "id");
            this.painter = Objects.requireNonNull(painter, "painter");
        }

        private void paint(Canvas c, Ink<S> ink) {
            int saved = c.save();
            try {
                c.translate(ink.dx, ink.dy);
                c.scale(ink.scale, ink.scale);
                var event = page.activePhase;
                long start = event == null ? 0 : System.nanoTime();
                try {
                    painter.paint(c, ink.bounds, ink.snapshot);
                } finally {
                    if (event != null) {
                        event.regionNanos += System.nanoTime() - start;
                        event.regionCalls++;
                    }
                }
            } finally {
                c.restoreToCount(saved);
            }
        }

        private void release() {
            if (cache != null) {
                cache.close();
                cache = null;
            }
            resident = false;
        }
    }

    /** Create once and pass the same handle to each plan in which the region is present. */
    public <S> Region<S> region(NodeId id, RegionPainter<S> painter) {
        requireIdle();
        return new Region<>(this, id, painter);
    }

    private static final class Placement<S> implements Step {
        final Region<S> region;
        final Ink<S> ink;
        final float left, top;
        final int width, height;
        boolean admitted;

        Placement(Region<S> region, S snapshot, Rect box, Rect visible, float scale) {
            this.region = region;
            // Snap hard clip edges in destination pixels, before translating into the layer.
            // The physical cache bounds then enforce the same clip on both cached and direct paths.
            int x = Math.round(visible.x() * scale), y = Math.round(visible.y() * scale);
            left = x;
            top = y;
            width = Math.round(visible.right() * scale) - x;
            height = Math.round(visible.bottom() * scale) - y;
            ink = new Ink<>(snapshot, new Rect(0, 0, box.width(), box.height()), scale,
                    box.x() * scale - x, box.y() * scale - y);
        }

        boolean fits() {
            return region.cache != null && region.width == width && region.height == height;
        }

        long reserve(long remaining) {
            long pixels = (long) width * height;
            if (pixels > remaining / 4) return remaining;
            admitted = true;
            return remaining - pixels * 4;
        }

        void prepare() {
            if (region.cache == null) {
                var page = region.page;
                region.cache = page.host.createPaintCache(page.label + "/" + region.id.value(),
                        width, height, region::paint);
                region.width = width;
                region.height = height;
            }
            // An unprepared PaintCache uses its direct, clipped transparent-group path.
            if (admitted) {
                region.resident = region.cache.prepare(ink, region.page.activePhase).status() != LayerUpdate.Status.UNAVAILABLE;
            } else {
                region.cache.pageBudgetMiss();
                region.resident = false;
            }
        }

        @Override public void draw(Canvas canvas, BorrowedFrame target) {
            var event = region.page.activePhase;
            if (event == null) {
                region.cache.drawInto(target, ink, left, top);
                return;
            }
            // A direct fallback invokes the region painter. A GL hit borrows a texture.
            long nested = event.regionNanos + event.borrowNanos;
            long start = System.nanoTime();
            try {
                event.presented(region.cache.drawInto(target, ink, left, top, event));
            } finally {
                event.compositeNanos += (System.nanoTime() - start) - (event.regionNanos + event.borrowNanos - nested);
            }
        }
    }

    // Retain the subset that already fits before admitting more regions. Do not let an oversized
    // page churn the host LRU every frame. Presentation order remains the plan's declared order.
    private void prepareRegions(Plan plan) {
        long remaining = host.cache.budget();
        for (var item : plan.visible.values()) {
            if (item.region.resident && item.fits()) remaining = item.reserve(remaining);
        }
        for (var item : plan.visible.values()) {
            if (!item.admitted) remaining = item.reserve(remaining);
        }
        for (var it = retained.iterator(); it.hasNext();) {
            var region = it.next();
            var next = plan.visible.get(region);
            if (next == null || !next.fits() || (region.resident && !next.admitted)) {
                region.release();
                it.remove();
            }
        }
        for (var item : plan.visible.values()) {
            retained.add(item.region);
            item.prepare();
        }
    }

    @FunctionalInterface
    private interface Step {
        void draw(Canvas canvas, BorrowedFrame target);
    }

    /** Build one ordered display list synchronously inside prepare. */
    public static final class Plan {
        private final PageRenderer page;
        private final LayoutSnapshot snapshot;
        private final Set<Region<?>> declared = new HashSet<>();
        private final Map<Region<?>, Placement<?>> visible = new LinkedHashMap<>();
        private final PresentationFrame frame;
        private final Viewport viewport;
        private final List<Step> steps = new ArrayList<>();
        private boolean building = true;

        private Plan(PageRenderer page, LayoutSnapshot snapshot, PresentationFrame frame, Viewport viewport) {
            this.page = page;
            this.snapshot = snapshot;
            this.frame = frame;
            this.viewport = viewport;
        }

        private void requireBuilding() {
            if (!building) throw new IllegalStateException("Page plan already finished");
        }

        public PresentationFrame frame() { return frame; }

        /**
         * Draw a clipped local foreground at its node's border, in declaration order. Supply immutable
         * values whose equality covers all paint inputs, including any theme and resource versions.
         * Missing, hidden and fully clipped nodes emit no ink. No opaque-coverage inference is made.
         */
        public <S> void region(Region<S> region, S snapshot) {
            requireBuilding();
            Objects.requireNonNull(snapshot, "snapshot");
            if (region.page != page) throw new IllegalArgumentException("Region belongs to another page");
            if (!declared.add(region)) throw new IllegalArgumentException("Duplicate region " + region.id);
            if (!frame.contains(region.id)) return;
            var box = frame.box(region.id);
            var clipped = box.border().intersect(box.clip());
            if (clipped.width() == 0 || clipped.height() == 0) return;
            var item = new Placement<>(region, snapshot, box.border(), clipped, viewport.pixelsPerUnit());
            if (item.width == 0 || item.height == 0) return;
            visible.put(region, item);
            steps.add(item);
        }

        /** Uncached host drawing in logical page coordinates. Runs on every presentation. */
        public void draw(BiConsumer<Canvas, PresentationFrame> paint) {
            requireBuilding();
            Objects.requireNonNull(paint, "paint");
            steps.add((canvas, target) -> {
                int saved = canvas.save();
                try {
                    canvas.scale(viewport.pixelsPerUnit(), viewport.pixelsPerUnit());
                    var event = page.activePhase;
                    long start = event == null ? 0 : System.nanoTime();
                    try {
                        paint.accept(canvas, frame);
                    } finally {
                        if (event != null) {
                            event.dynamicNanos += System.nanoTime() - start;
                            event.dynamicCalls++;
                        }
                    }
                } finally {
                    canvas.restoreToCount(saved);
                }
            });
        }
    }

    private void checkOpen() {
        if (closed) throw new IllegalStateException("Closed page: " + label);
        host.capabilities();
    }

    private void requireIdle() {
        checkOpen();
        if (busy) throw new IllegalStateException("Page in use: " + label);
    }

    /** A failed preparation never leaves a partially updated plan available for presentation. */
    public PresentationFrame prepare(LayoutTree tree, Viewport viewport, Consumer<Plan> build) {
        requireIdle();
        SkijaRenderBridge.assertOutsideSkijaPass();
        var event = PagePhase.start(host, this, label, "prepare");
        activePhase = event;
        busy = true;
        Plan previous = prepared;
        prepared = null;
        try {
            Objects.requireNonNull(build, "build");
            LayoutSnapshot snapshot;
            PresentationFrame frame;
            long start = event == null ? 0 : System.nanoTime();
            try {
                snapshot = engine.layout(tree, viewport);
                frame = previous != null && previous.snapshot == snapshot && previous.viewport.equals(viewport)
                        ? previous.frame
                        : PresentationFrame.create(tree, snapshot, viewport, Map.of(), new PresentationFrame.Offset(0, 0));
            } finally {
                if (event != null) event.layoutNanos = System.nanoTime() - start;
            }
            var plan = new Plan(this, snapshot, frame, viewport);
            if (event != null) start = System.nanoTime();
            try {
                build.accept(plan);
            } finally {
                if (event != null) event.buildNanos = System.nanoTime() - start;
                plan.building = false;
            }
            if (event != null) start = System.nanoTime();
            try {
                prepareRegions(plan);
            } finally {
                if (event != null) event.cacheNanos = System.nanoTime() - start - event.regionNanos - event.rasterNanos;
            }
            prepared = plan;
            if (event != null) event.success = true;
            return frame;
        } catch (RuntimeException | Error failure) {
            for (var region : retained) {
                try { region.release(); }
                catch (RuntimeException | Error cleanup) { failure.addSuppressed(cleanup); }
            }
            retained.removeIf(region -> region.cache == null);
            throw failure;
        } finally {
            busy = false;
            activePhase = null;
            if (event != null) event.commit();
        }
    }

    /** The exact immutable geometry supplied to the callbacks of the prepared plan. */
    public PresentationFrame frame() {
        checkOpen();
        if (prepared == null) throw new IllegalStateException("Page not prepared: " + label);
        return prepared.frame;
    }

    /** Use only when the host supports direct main rendering. */
    public void drawMain() {
        frame();
        host.drawMain((canvas, target) -> drawInto(target));
    }

    /** Present synchronously without retaining any part of the destination frame. */
    public void drawInto(BorrowedFrame target) {
        requireIdle();
        if (prepared == null) throw new IllegalStateException("Page not prepared: " + label);
        var event = PagePhase.start(host, this, label, "draw");
        activePhase = event;
        busy = true;
        try {
            target.requireLayerDestination(0);
            var canvas = target.surface().getCanvas();
            var viewport = prepared.viewport;
            float scale = viewport.pixelsPerUnit();
            int saved = canvas.save();
            try {
                canvas.clipRect(io.github.humbleui.types.Rect.makeWH(viewport.width() * scale, viewport.height() * scale));
                for (var step : prepared.steps) step.draw(canvas, target);
            } finally {
                canvas.restoreToCount(saved);
            }
            if (event != null) event.success = true;
        } finally {
            busy = false;
            activePhase = null;
            if (event != null) event.commit();
        }
    }

    @Override public void close() {
        if (closed) return;
        requireIdle();
        SkijaRenderBridge.assertOutsideSkijaPass();
        prepared = null;
        for (var region : retained) region.release();
        retained.clear();
        engine.close();
        host.pages.remove(this);
        closed = true;
    }
}
