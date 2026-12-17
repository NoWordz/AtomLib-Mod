// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.mixin.client.GlRenderBackendAccess;
import com.atom.lib.mixin.client.VulkanCommandAccess;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.device.GpuDevice;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.backend.vulkan.VulkanConst;
import com.mojang.renderpearl.backend.vulkan.VulkanDevice;
import com.mojang.renderpearl.backend.vulkan.VulkanGpuTexture;
import io.github.humbleui.skija.BackendRenderTarget;
import io.github.humbleui.skija.BackendTexture;
import io.github.humbleui.skija.ColorAlphaType;
import io.github.humbleui.skija.BlendMode;
import io.github.humbleui.skija.ColorType;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.ImageInfo;
import io.github.humbleui.skija.FilterTileMode;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.SamplingMode;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.skija.SurfaceOrigin;
import io.github.humbleui.skija.VkImageInfo;
import io.github.humbleui.skija.VulkanAlloc;
import io.github.humbleui.types.Rect;
import java.util.List;
import java.util.Objects;
import java.util.function.Function;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK;
import org.lwjgl.vulkan.VkImageMemoryBarrier;

import static org.lwjgl.vulkan.VK12.*;

/** Shared-queue Skija rendering between Minecraft GUI draw ranges. */
final class VulkanGuiBackend implements AutoCloseable, VulkanLayerDevice {
    private static final int COPY_AND_SAMPLE = GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_COPY_DST
            | GpuTexture.USAGE_TEXTURE_BINDING;
    private static final int OUTPUT = COPY_AND_SAMPLE | GpuTexture.USAGE_RENDER_ATTACHMENT;
    private static final int ALL_MEMORY = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT;
    private static final int COLOR_ACCESS = VK_ACCESS_COLOR_ATTACHMENT_READ_BIT | VK_ACCESS_COLOR_ATTACHMENT_WRITE_BIT;
    private final GpuDevice device;
    private final VulkanDevice vulkan;
    private final DirectContext context;
    private GpuTexture captureInput;
    private GpuTexture itemInput;
    private GpuTexture spriteInput;
    private Surface recording;
    private static final boolean REUSE_BACKDROP_SURFACE = Boolean.getBoolean("atomlib.experimental.vulkanBackdropSurfaceReuse");
    private Surface backdropScratch;
    private int backdropWidth, backdropHeight;
    private boolean painting;
    private VulkanLayerBatch<GpuTexture> batch;
    private boolean batchUnavailable;
    private boolean ownershipUnresolved;
    private boolean closed;

    VulkanGuiBackend(GpuDevice device) {
        this.device = device;
        vulkan = (VulkanDevice) ((GlRenderBackendAccess.Device) device).atomlib$backend();
        var logical = vulkan.vkDevice();
        var queue = vulkan.graphicsQueue();
        context = DirectContext.makeVulkan(vulkan.instance().vkInstance().address(),
                logical.getPhysicalDevice().address(), logical.address(), queue.vkQueue().address(),
                queue.queueFamilyIndex(), VK.getFunctionProvider().getFunctionAddress("vkGetInstanceProcAddr"),
                logical.getCapabilities().vkGetDeviceProcAddr, VK_API_VERSION_1_2);
    }

    private void assertIdleDevice() {
        if (painting || closed || RenderSystem.getDevice() != device) {
            throw new IllegalStateException("Outside a live Vulkan paint is required");
        }
    }

    private void assertIdle() {
        assertIdleDevice();
        requireKnownOwnership();
        if (batchUnavailable) throw new IllegalStateException("Vulkan GUI batch lost its render context");
    }

    private long hostWorkRevision;

    long hostWorkRevision() {
        return hostWorkRevision;
    }

    @Override public void beforeHostWork() {
        assertIdle();
        if (batch != null) batch.finish();
        hostWorkRevision++;
    }

    void beforeMainColorCopy(GpuTexture layerOutput, GpuTexture copyDestination) {
        assertIdle();
        if (batch != null && (!batch.isOverlay(layerOutput) || batch.holdsInput(copyDestination))) batch.finish();
    }

    void paintWithBatch(String label, GpuTexture blur, GpuTexture output, Runnable painter) {
        assertIdle();
        if (batch != null) throw new IllegalStateException("Vulkan GUI batches cannot overlap");
        var group = new VulkanLayerBatch<>(blur, output, () -> context.submit(false),
                this::abandonBatchContext, this::returnOutputs);
        var event = VulkanGuiBatchEvent.TYPE.isEnabled() ? new VulkanGuiBatchEvent() : null;
        if (event != null) event.begin();
        batch = group;
        boolean completed = false;
        try {
            try (group) {
                painter.run();
            }
            group.requireReturned();
            completed = true;
        } finally {
            batch = null;
            if (event != null) {
                event.layer = label;
                event.acquiredSurfaces = group.acquiredCount();
                event.flushedSurfaces = group.flushedCount();
                event.skijaSubmitCalls = group.submitCount();
                event.successfulSkijaSubmits = group.successfulSubmitCount();
                event.returnedSurfaces = group.returnedCount();
                event.hostHandoffSubmits = group.handoffCount();
                event.completed = completed;
                event.ownershipUnresolved = ownershipUnresolved;
                event.commit();
            }
        }
    }

    private void abandonBatchContext() {
        batchUnavailable = true;
        try {
            context.abandon();
        } catch (RuntimeException | Error failure) {
            ownershipUnresolved = true;
            throw failure;
        }
    }

    private void returnOutputs(List<GpuTexture> outputs, GpuTexture sampledInput) {
        requireKnownOwnership();
        try {
            var encoder = device.createCommandEncoder();
            for (var output : outputs) {
                transition(output, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, COLOR_ACCESS,
                        VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, false);
            }
            if (sampledInput != null) {
                transition(sampledInput, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_ACCESS_SHADER_READ_BIT,
                        VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, false);
            }
            encoder.submit();
        } catch (RuntimeException | Error failure) {
            batchUnavailable = true;
            ownershipUnresolved = true;
            throw failure;
        }
    }

    private void requireKnownOwnership() {
        if (ownershipUnresolved) throw new IllegalStateException("Vulkan GUI image ownership is unresolved");
    }

    GpuTexture newInput(String label, int width, int height) {
        return device.createTexture(label, COPY_AND_SAMPLE, GpuFormat.RGBA8_UNORM, width, height, 1, 1);
    }

    GpuTexture newOutput(String label, int width, int height) {
        return device.createTexture(label, OUTPUT, GpuFormat.RGBA8_UNORM, width, height, 1, 1);
    }

    record OutputSurface(BackendRenderTarget target, Surface surface) implements AutoCloseable {
        @Override
        public void close() {
            try (target; surface) {}
        }
    }

    OutputSurface wrapOutput(GpuTexture output) {
        beforeHostWork();
        int usage = VulkanConst.textureUsageToVk(output.usage(), output.getFormat());
        var target = BackendRenderTarget.makeVulkan(output.getWidth(0), output.getHeight(0),
                ((VulkanGpuTexture) output).vkImage(), VK_IMAGE_TILING_OPTIMAL,
                VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, VK_FORMAT_R8G8B8A8_UNORM, usage, 1, 1);
        try {
            return new OutputSurface(target, Surface.wrapBackendRenderTarget(context, target, SurfaceOrigin.TOP_LEFT,
                    ColorType.RGBA_8888, null));
        } catch (RuntimeException | Error failure) {
            target.close();
            throw failure;
        }
    }

    @Override public void checkLayerDevice() {
        requireKnownOwnership();
        if (closed || batchUnavailable || RenderSystem.tryGetDevice() != device)
            throw new IllegalStateException("Vulkan layer device lost");
    }

    @Override public DirectContext layerContext() {
        checkLayerDevice();
        return context;
    }

    @Override public void paintLayer(Surface surface, java.util.function.Consumer<io.github.humbleui.skija.Canvas> painter) {
        assertIdle();
        // Private surface on this queue. Never publish from a GUI painter or a detached recording.
        paint(surface, (canvas, frame) -> {
            canvas.clear(0);
            painter.accept(canvas);
        });
        context.flush(surface);
        if (!context.submit(false)) throw new IllegalStateException("Vulkan layer submission failed");
    }

    @Override public Surface allocateLayerSurface(int width, int height) {
        return Surface.makeRenderTarget(context, false,
                new ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL),
                1, SurfaceOrigin.TOP_LEFT, null);
    }

    Surface newSurface(int width, int height) {
        return Objects.requireNonNull(allocateLayerSurface(width, height), "Skija Vulkan render target unavailable");
    }

    <T> T withContext(Function<DirectContext, T> action) {
        beforeHostWork();
        return action.apply(context);
    }

    void record(int width, int height, BorrowedFramePainter painter) {
        beforeHostWork();
        if (recording == null || recording.getWidth() != width || recording.getHeight() != height) {
            if (recording != null) recording.close();
            recording = newSurface(width, height);
        }
        try {
            paint(recording, painter);
        } finally {
            context.flushAndSubmit(false);
        }
    }

    private void paint(Surface surface, BorrowedFramePainter painter) {
        var frame = new BorrowedFrame(context, null, surface, () -> !closed && RenderSystem.getDevice() == device);
        frame.setDestination(0, surface == recording);
        var canvas = surface.getCanvas();
        int saves = canvas.getSaveCount();
        SkijaRenderBridge.enterDevicePass();
        painting = true;
        try {
            canvas.save();
            painter.paint(canvas, frame);
            if (canvas.getSaveCount() <= saves) throw new IllegalStateException("Painter over-restored Canvas");
        } finally {
            frame.invalidate();
            painting = false;
            SkijaRenderBridge.exitDevicePass();
            canvas.restoreToCount(saves);
        }
    }

    /** Raw backdrop is kept in the Minecraft copy. Overlay Skija owns only its own drawing. */
    void draw(GpuTexture output, OutputSurface overlay, BorrowedFramePainter painter) {
        draw(output, overlay, painter, true);
    }

    void draw(GpuTexture output, OutputSurface overlay, BorrowedFramePainter painter, boolean clear) {
        assertIdle();
        var group = batch != null && batch.beforeDraw(output) ? batch : null;
        var encoder = device.createCommandEncoder();
        try {
            transition(output, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, COLOR_ACCESS,
                    VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, true);
            encoder.submit();
        } catch (RuntimeException | Error failure) {
            if (group != null) {
                // A failed native submission can leave the acquire's execution status unknown.
                ownershipUnresolved = true;
                group.abort(failure);
            }
            throw failure;
        }
        if (group != null) {
            group.acquired(output);
            paintBatched(group, overlay.surface(), painter, clear);
            return;
        }
        try {
            if (clear) overlay.surface().getCanvas().clear(0);
            paint(overlay.surface(), painter);
        } finally {
            try {
                context.flushAndSubmit(overlay.surface(), false);
            } finally {
                transition(output, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, COLOR_ACCESS,
                        VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, false);
                encoder.submit();
            }
        }
    }

    private void paintBatched(VulkanLayerBatch<GpuTexture> group, Surface surface,
                              BorrowedFramePainter painter, boolean clear) {
        Throwable paintFailure = null;
        try {
            if (clear) surface.getCanvas().clear(0);
            paint(surface, painter);
        } catch (RuntimeException | Error failure) {
            paintFailure = failure;
            throw failure;
        } finally {
            flushBatched(group, surface, paintFailure);
        }
    }

    private void flushBatched(VulkanLayerBatch<GpuTexture> group, Surface surface, Throwable paintFailure) {
        try {
            if (paintFailure == null) context.flush(surface);
            else context.flush(); // Work recorded before the error may not reach the output.
            group.flushed();
        } catch (RuntimeException | Error failure) {
            group.abort(failure);
            if (paintFailure == null) throw failure;
            if (paintFailure != failure) paintFailure.addSuppressed(failure);
        }
    }

    /** Samples the copied host color in the same Skija pass that paints the blur. */
    boolean drawBorrowedBackdrop(GpuTexture source, GpuTexture input, GpuTexture output,
                                 OutputSurface overlay, Rect sourceBounds,
                                 java.util.function.Function<Image, BorrowedFramePainter> painter) {
        assertIdle();
        if (batch != null) {
            if (!batch.beforeDraw(output)) return false;
            drawBorrowedBatched(batch, source, input, output, overlay, sourceBounds, painter);
            return true;
        }
        beforeHostWork();
        var encoder = device.createCommandEncoder();
        boolean returned = false;
        try {
            encoder.copyTextureToTexture(source, input, 0, 0, 0, 0, 0,
                    source.getWidth(0), source.getHeight(0));
            transition(input, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_ACCESS_SHADER_READ_BIT,
                    VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, true);
            transition(output, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, COLOR_ACCESS,
                    VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, true);
            encoder.submit();
            var surface = backdropSurface(source.getWidth(0), source.getHeight(0));
            try (var temporary = REUSE_BACKDROP_SURFACE ? null : surface;
                 var borrowed = borrowInput(input, ColorAlphaType.OPAQUE, SurfaceOrigin.BOTTOM_LEFT);
                 var shader = borrowed.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.DEFAULT, null);
                 var materialize = new Paint().setBlendMode(BlendMode.SRC).setShader(shader)) {
                // Match captureInto's native RGBA8 materialization before linear sampling.
                // Keep it in the blur submission rather than returning a separate capture.
                surface.getCanvas().drawRect(backdropWriteBounds(sourceBounds, source.getWidth(0), source.getHeight(0)),
                        materialize);
                try (var snapshot = surface.makeImageSnapshot()) {
                    Throwable paintFailure = null;
                    try {
                        overlay.surface().getCanvas().clear(0);
                        paint(overlay.surface(), (canvas, frame) -> painter.apply(snapshot).paint(canvas, frame));
                    } catch (RuntimeException | Error failure) {
                        paintFailure = failure;
                        throw failure;
                    } finally {
                        try {
                            // The painter may fail before connecting its scratch reads to the output.
                            context.flush();
                            if (!context.submit(false)) {
                                throw new IllegalStateException("Skija rejected the borrowed Vulkan backdrop submission");
                            }
                            transition(output, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, COLOR_ACCESS,
                                    VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, false);
                            transition(input, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_ACCESS_SHADER_READ_BIT,
                                    VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, false);
                            encoder.submit();
                            returned = true;
                        } catch (RuntimeException | Error submitFailure) {
                            if (paintFailure == null) throw submitFailure;
                            if (paintFailure != submitFailure) paintFailure.addSuppressed(submitFailure);
                        }
                    }
                }
            }
            return true;
        } catch (RuntimeException | Error failure) {
            if (!returned) {
                batchUnavailable = true;
                ownershipUnresolved = true;
            } else {
                // A painter failure can leave partial blur pixels after ownership is returned.
                beforeHostWork();
                device.createCommandEncoder().clearColorTexture(output, new org.joml.Vector4f(0, 0, 0, 0));
            }
            throw failure;
        }
    }

    private static final class BackdropPins implements AutoCloseable {
        private Surface temporary;
        private Image source, snapshot;

        @Override
        public void close() {
            try (var ownedSurface = temporary; var borrowedImage = source; var capturedImage = snapshot) {
                // Close in reverse order after the batch no longer samples these resources.
            }
        }
    }

    private void drawBorrowedBatched(VulkanLayerBatch<GpuTexture> group, GpuTexture source, GpuTexture input,
                                     GpuTexture output, OutputSurface overlay, Rect sourceBounds,
                                     Function<Image, BorrowedFramePainter> painter) {
        beforeHostWork();
        int width = source.getWidth(0);
        int height = source.getHeight(0);
        var pins = new BackdropPins();
        Runnable unpin = pins::close;
        var encoder = device.createCommandEncoder();
        try {
            encoder.copyTextureToTexture(source, input, 0, 0, 0, 0, 0, width, height);
            transition(input, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_ACCESS_SHADER_READ_BIT,
                    VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, true);
            transition(output, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, COLOR_ACCESS,
                    VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, true);
            encoder.submit();
        } catch (RuntimeException | Error failure) {
            ownershipUnresolved = true;
            group.abort(failure);
            throw failure;
        }
        group.acquired(output);
        group.borrowedInput(input, unpin);
        try {
            Surface surface = backdropSurface(width, height);
            if (!REUSE_BACKDROP_SURFACE) pins.temporary = surface;
            pins.source = borrowInput(input, ColorAlphaType.OPAQUE, SurfaceOrigin.BOTTOM_LEFT);
            try (var shader = pins.source.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.DEFAULT, null);
                 var materialize = new Paint().setBlendMode(BlendMode.SRC).setShader(shader)) {
                surface.getCanvas().drawRect(backdropWriteBounds(sourceBounds, width, height), materialize);
                pins.snapshot = surface.makeImageSnapshot();
            }
        } catch (RuntimeException | Error failure) {
            flushBatched(group, overlay.surface(), failure);
            throw failure;
        }
        paintBatched(group, overlay.surface(), (canvas, frame) -> painter.apply(pins.snapshot).paint(canvas, frame), true);
    }

    private Surface backdropSurface(int width, int height) {
        if (!REUSE_BACKDROP_SURFACE) return newSurface(width, height);
        if (backdropScratch == null || backdropWidth != width || backdropHeight != height) {
            Surface next = newSurface(width, height);
            if (backdropScratch != null) backdropScratch.close();
            backdropScratch = next;
            backdropWidth = width;
            backdropHeight = height;
        }
        // The last snapshot closed after submission. The next paint replaces all pixels it samples.
        return backdropScratch;
    }

    private static Rect backdropWriteBounds(Rect source, int width, int height) {
        if (source == null || !(source.getLeft() >= 0 && source.getTop() >= 0
                && source.getRight() <= width && source.getBottom() <= height
                && source.getWidth() > 0 && source.getHeight() > 0)) {
            return Rect.makeWH(width, height);
        }
        // Retain the full-size pixel grid and a one-texel halo for the first linear read.
        return Rect.makeLTRB((float) Math.max(0, Math.floor(source.getLeft()) - 1),
                (float) Math.max(0, Math.floor(source.getTop()) - 1),
                (float) Math.min(width, Math.ceil(source.getRight()) + 1),
                (float) Math.min(height, Math.ceil(source.getBottom()) + 1));
    }

    /** A retainable result is usable only after checked submit and native hand-back. */
    void drawRetainable(GpuTexture output, OutputSurface overlay, BorrowedFramePainter painter) {
        beforeHostWork();
        var encoder = device.createCommandEncoder();
        boolean returned = false;
        try {
            transition(output, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, COLOR_ACCESS,
                    VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, true);
            encoder.submit();
            Throwable paintFailure = null;
            try {
                overlay.surface().getCanvas().clear(0);
                paint(overlay.surface(), painter);
            } catch (RuntimeException | Error failure) {
                paintFailure = failure;
                throw failure;
            } finally {
                try {
                    if (paintFailure == null) {
                        context.flush(overlay.surface());
                    } else {
                        // A failed painter may leave its off-screen work disconnected from the output.
                        context.flush();
                    }
                    if (!context.submit(false)) throw new IllegalStateException("Skija could not submit retained GUI ink");
                    transition(output, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, COLOR_ACCESS,
                            VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, false);
                    encoder.submit();
                    returned = true;
                } catch (RuntimeException | Error handoffFailure) {
                    if (paintFailure == null) throw handoffFailure;
                    if (paintFailure != handoffFailure) paintFailure.addSuppressed(handoffFailure);
                }
            }
        } finally {
            if (!returned) ownershipUnresolved = true;
        }
    }

    /** Copy color to an independent Skija-owned image. World captures use all raw RGB as visible. */
    Image capture(GpuTexture source, ColorAlphaType alpha) {
        return capture(source, alpha, SurfaceOrigin.BOTTOM_LEFT);
    }

    Image capture(GpuTexture source, ColorAlphaType alpha, SurfaceOrigin origin) {
        beforeHostWork();
        int width = source.getWidth(0), height = source.getHeight(0);
        boolean items = alpha == ColorAlphaType.PREMUL;
        boolean sprite = origin == SurfaceOrigin.TOP_LEFT;
        GpuTexture input = sprite ? spriteInput : items ? itemInput : captureInput;
        if (input == null || input.getWidth(0) != width || input.getHeight(0) != height) {
            if (input != null) {
                drain();
                input.close();
            }
            input = newInput(sprite ? "AtomLib sprite capture" : items ? "AtomLib item capture" : "AtomLib world capture", width, height);
            if (sprite) spriteInput = input;
            else if (items) itemInput = input;
            else captureInput = input;
        }
        return captureInto(source, input, alpha, origin);
    }

    Image captureReplacementBackdrop(GpuTexture source, GpuTexture input) {
        beforeHostWork();
        try {
            return captureInto(source, input, ColorAlphaType.OPAQUE, SurfaceOrigin.BOTTOM_LEFT);
        } catch (RuntimeException | Error failure) {
            // The native GUI samples this input. Block further use or retirement
            // when a failed capture may have left it in Skija's layout or queue.
            batchUnavailable = true;
            ownershipUnresolved = true;
            throw failure;
        }
    }

    private Image captureInto(GpuTexture source, GpuTexture input, ColorAlphaType alpha, SurfaceOrigin origin) {
        int width = source.getWidth(0), height = source.getHeight(0);
        var encoder = device.createCommandEncoder();
        encoder.copyTextureToTexture(source, input, 0, 0, 0, 0, 0, width, height);
        transition(input, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_ACCESS_SHADER_READ_BIT,
                VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, true);
        encoder.submit();
        try (var borrowed = borrowInput(input, alpha, origin); var surface = newSurface(width, height);
             var shader = borrowed.makeShader(FilterTileMode.CLAMP, FilterTileMode.CLAMP, SamplingMode.DEFAULT, null);
             var paint = new Paint().setBlendMode(BlendMode.SRC).setShader(shader)) {
            // Record a real sampling draw before taking the snapshot. Some
            // full-size image draws can be represented as a reference to the input.
            surface.getCanvas().drawRect(Rect.makeWH(width, height), paint);
            Image result = surface.makeImageSnapshot();
            try {
                context.flushAndSubmit(false);
                return result;
            } catch (RuntimeException | Error failure) {
                result.close();
                throw failure;
            }
        } finally {
            transition(input, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_ACCESS_SHADER_READ_BIT,
                    VK_PIPELINE_STAGE_FRAGMENT_SHADER_BIT, false);
            encoder.submit();
        }
    }

    private Image borrowInput(GpuTexture input, ColorAlphaType alpha, SurfaceOrigin origin) {
        var info = new VkImageInfo(((VulkanGpuTexture) input).vkImage(), new VulkanAlloc(0, 0, 0, 0),
                VK_IMAGE_TILING_OPTIMAL, VK_IMAGE_LAYOUT_SHADER_READ_ONLY_OPTIMAL, VK_FORMAT_R8G8B8A8_UNORM,
                VulkanConst.textureUsageToVk(input.usage(), input.getFormat()), 1, 1,
                VK_QUEUE_FAMILY_IGNORED, false, VK_SHARING_MODE_EXCLUSIVE);
        try (var backend = BackendTexture.makeVulkan(input.getWidth(0), input.getHeight(0), info)) {
            return Image.borrowTextureFrom(context, backend, origin, ColorType.RGBA_8888,
                    alpha, null, null);
        }
    }

    private void transition(GpuTexture texture, int layout, int skijaAccess, int skijaStage, boolean acquire) {
        var commands = ((VulkanCommandAccess) vulkan.createCommandEncoder()).atomlib$commandBuffer();
        try (var stack = MemoryStack.stackPush()) {
            var barriers = VkImageMemoryBarrier.calloc(1, stack);
            var barrier = barriers.get(0).sType$Default()
                    .srcAccessMask(acquire ? ALL_MEMORY : skijaAccess).dstAccessMask(acquire ? skijaAccess : ALL_MEMORY)
                    .oldLayout(acquire ? VK_IMAGE_LAYOUT_GENERAL : layout)
                    .newLayout(acquire ? layout : VK_IMAGE_LAYOUT_GENERAL)
                    .srcQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED).dstQueueFamilyIndex(VK_QUEUE_FAMILY_IGNORED)
                    .image(((VulkanGpuTexture) texture).vkImage());
            barrier.subresourceRange().aspectMask(VK_IMAGE_ASPECT_COLOR_BIT).levelCount(1).layerCount(1);
            int all = VK_PIPELINE_STAGE_ALL_COMMANDS_BIT;
            vkCmdPipelineBarrier(commands, acquire ? all : skijaStage, acquire ? skijaStage : all,
                    0, null, null, barriers);
        }
    }

    void drain() {
        if (closed) return;
        assertIdleDevice();
        requireKnownOwnership();
        if (batch != null) batch.finish();
        var encoder = device.createCommandEncoder();
        try (var fence = encoder.createFence()) {
            encoder.submit();
            if (!fence.awaitCompletion(Long.MAX_VALUE)) {
                throw new IllegalStateException("Could not retire Vulkan layer resources");
            }
        }
        context.flushAndSubmit(true);
    }

    @Override
    public void close() {
        if (closed) return;
        assertIdleDevice();
        drain();
        closed = true;
        if (recording != null) recording.close();
        if (backdropScratch != null) backdropScratch.close();
        if (captureInput != null) captureInput.close();
        if (itemInput != null) itemInput.close();
        if (spriteInput != null) spriteInput.close();
        context.close();
    }
}
