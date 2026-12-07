// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Tracks ownership of the two private outputs of one GUI replacement layer. */
final class VulkanLayerBatch<T> implements AutoCloseable {
    private final T backdrop;
    private final T overlay;
    private final BooleanSupplier submit;
    private final Runnable abandon;
    private final Consumer<List<T>> handBack;
    private final ArrayList<T> pending = new ArrayList<>(2);
    private int acquired;
    private int flushed;
    private int submits;
    private int successfulSubmits;
    private int returned;
    private int handoffs;
    private boolean failed;

    VulkanLayerBatch(T backdrop, T overlay, BooleanSupplier submit, Runnable abandon, Consumer<List<T>> handBack) {
        this.backdrop = backdrop;
        this.overlay = overlay;
        this.submit = submit;
        this.abandon = abandon;
        this.handBack = handBack;
    }

    boolean isOverlay(T output) { return output == overlay; }

    boolean beforeDraw(T output) {
        boolean belongsToLayer = output == backdrop || isOverlay(output);
        // An already acquired image is not back in the host's GENERAL layout.
        if (!belongsToLayer) {
            finish();
        } else {
            for (T acquired : pending) {
                if (acquired == output) {
                    finish();
                    break;
                }
            }
        }
        return belongsToLayer;
    }

    void acquired(T output) {
        pending.add(output);
        acquired++;
    }

    void flushed() {
        flushed++;
    }

    void finish() {
        if (pending.isEmpty()) return;
        try {
            submits++;
            if (!submit.getAsBoolean()) throw new IllegalStateException("Skija rejected the Vulkan GUI batch");
            successfulSubmits++;
        } catch (RuntimeException | Error failure) {
            abort(failure);
            throw failure;
        }
        release();
    }

    @Override
    public void close() { finish(); }

    void abort(Throwable failure) {
        failed = true;
        try {
            // Prevent deferred commands from being submitted after the host has the images back.
            abandon.run();
        } catch (RuntimeException | Error cleanup) {
            pending.clear();
            failure.addSuppressed(cleanup);
            return;
        }
        try {
            if (!pending.isEmpty()) release();
        } catch (RuntimeException | Error cleanup) {
            failure.addSuppressed(cleanup);
        }
    }

    private void release() {
        try {
            handBack.accept(pending);
            returned += pending.size();
            handoffs++;
        } catch (RuntimeException | Error failure) {
            failed = true;
            throw failure;
        } finally {
            pending.clear();
        }
    }

    void requireReturned() {
        if (failed || !pending.isEmpty()) throw new IllegalStateException("Vulkan GUI batch cannot be consumed");
    }

    int acquiredCount() { return acquired; }
    int flushedCount() { return flushed; }
    int submitCount() { return submits; }
    int successfulSubmitCount() { return successfulSubmits; }
    int returnedCount() { return returned; }
    int handoffCount() { return handoffs; }
}
