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
import java.util.Objects;
import java.util.function.Function;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.vulkan.VK;
import org.lwjgl.vulkan.VkImageMemoryBarrier;

import static org.lwjgl.vulkan.VK12.*;

/** Shared-queue Skija rendering between Minecraft GUI draw ranges. */
final class VulkanGuiBackend implements AutoCloseable {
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
    private boolean painting;
    private boolean closed;
    private boolean retainedOwnershipUnresolved;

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

    void assertIdle() {
        requireKnownOwnership();
        if (painting || closed || RenderSystem.getDevice() != device) {
            throw new IllegalStateException("Outside a live Vulkan paint is required");
        }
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

    Surface newSurface(int width, int height) {
        return Objects.requireNonNull(Surface.makeRenderTarget(context, false,
                new ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL),
                1, SurfaceOrigin.TOP_LEFT, null), "Skija Vulkan render target unavailable");
    }

    <T> T withContext(Function<DirectContext, T> action) {
        assertIdle();
        return action.apply(context);
    }

    void record(int width, int height, BorrowedFramePainter painter) {
        assertIdle();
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
        painting = true;
        var frame = new BorrowedFrame(context, null, surface, () -> !closed && RenderSystem.getDevice() == device);
        var canvas = surface.getCanvas();
        int saves = canvas.getSaveCount();
        canvas.save();
        try {
            painter.paint(canvas, frame);
        } finally {
            frame.invalidate();
            painting = false;
            canvas.restoreToCount(saves);
        }
    }

    /** Raw backdrop is kept in the Minecraft copy. Overlay Skija owns only its own drawing. */
    void draw(GpuTexture output, OutputSurface overlay, BorrowedFramePainter painter) {
        draw(output, overlay, painter, true);
    }

    void draw(GpuTexture output, OutputSurface overlay, BorrowedFramePainter painter, boolean clear) {
        assertIdle();
        var encoder = device.createCommandEncoder();
        transition(output, VK_IMAGE_LAYOUT_COLOR_ATTACHMENT_OPTIMAL, COLOR_ACCESS,
                VK_PIPELINE_STAGE_COLOR_ATTACHMENT_OUTPUT_BIT, true);
        encoder.submit();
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

    /** A retainable result is usable only after checked submit and native hand-back. */
    void drawRetainable(GpuTexture output, OutputSurface overlay, BorrowedFramePainter painter) {
        assertIdle();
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
            if (!returned) retainedOwnershipUnresolved = true;
        }
    }

    private void requireKnownOwnership() {
        if (retainedOwnershipUnresolved) throw new IllegalStateException("Vulkan retained GUI ownership is unresolved");
    }

    /** Copy color to an independent Skija-owned image. World captures use all raw RGB as visible. */
    Image capture(GpuTexture source, ColorAlphaType alpha) {
        return capture(source, alpha, SurfaceOrigin.BOTTOM_LEFT);
    }

    Image capture(GpuTexture source, ColorAlphaType alpha, SurfaceOrigin origin) {
        assertIdle();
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
        requireKnownOwnership();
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
        assertIdle();
        drain();
        closed = true;
        if (recording != null) recording.close();
        if (captureInput != null) captureInput.close();
        if (itemInput != null) itemInput.close();
        if (spriteInput != null) spriteInput.close();
        context.close();
    }
}
