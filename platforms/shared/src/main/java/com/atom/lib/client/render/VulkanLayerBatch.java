// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.BiConsumer;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Tracks ownership of one GUI replacement layer's outputs and its optional sampled input. */
final class VulkanLayerBatch<T> implements AutoCloseable {
    private final T backdrop;
    private final T overlay;
    private final BooleanSupplier submit;
    private final Runnable abandon;
    private final BiConsumer<List<T>, T> handBack;
    private final ArrayList<T> pending = new ArrayList<>(2);
    private T input;
    private Runnable unpinInput;
    private int acquired;
    private int flushed;
    private int submits;
    private int successfulSubmits;
    private int returned;
    private int handoffs;
    private boolean failed;

    VulkanLayerBatch(T backdrop, T overlay, BooleanSupplier submit, Runnable abandon, Consumer<List<T>> handBack) {
        this(backdrop, overlay, submit, abandon, (outputs, input) -> handBack.accept(outputs));
    }

    VulkanLayerBatch(T backdrop, T overlay, BooleanSupplier submit, Runnable abandon, BiConsumer<List<T>, T> handBack) {
        this.backdrop = backdrop;
        this.overlay = overlay;
        this.submit = submit;
        this.abandon = abandon;
        this.handBack = handBack;
    }

    boolean isOverlay(T output) { return output == overlay; }

    boolean holdsInput(T texture) { return texture != null && texture == input; }

    void borrowedInput(T texture, Runnable unpin) {
        if (input != null || pending.isEmpty()) throw new IllegalStateException("Invalid Vulkan batch input reservation");
        input = Objects.requireNonNull(texture);
        unpinInput = Objects.requireNonNull(unpin);
    }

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
        if (failed) return;
        failed = true;
        try {
            // Prevent deferred commands from being submitted after the host has the images back.
            abandon.run();
        } catch (RuntimeException | Error cleanup) {
            if (failure != cleanup) failure.addSuppressed(cleanup);
            clear(failure);
            return;
        }
        try {
            if (!pending.isEmpty()) release();
        } catch (RuntimeException | Error cleanup) {
            if (failure != cleanup) failure.addSuppressed(cleanup);
        }
    }

    private void release() {
        Throwable handoffFailure = null;
        try {
            handBack.accept(pending, input);
            returned += pending.size();
            handoffs++;
        } catch (RuntimeException | Error failure) {
            failed = true;
            handoffFailure = failure;
            throw failure;
        } finally {
            clear(handoffFailure);
        }
    }

    private void clear(Throwable failure) {
        pending.clear();
        input = null;
        Runnable unpin = unpinInput;
        unpinInput = null;
        if (unpin == null) return;
        try {
            unpin.run();
        } catch (RuntimeException | Error cleanup) {
            failed = true;
            if (failure == null) throw cleanup;
            if (failure != cleanup) failure.addSuppressed(cleanup);
        }
    }

    void requireReturned() {
        if (failed || !pending.isEmpty() || input != null) throw new IllegalStateException("Vulkan GUI batch cannot be consumed");
    }

    int acquiredCount() { return acquired; }
    int flushedCount() { return flushed; }
    int submitCount() { return submits; }
    int successfulSubmitCount() { return successfulSubmits; }
    int returnedCount() { return returned; }
    int handoffCount() { return handoffs; }
}
