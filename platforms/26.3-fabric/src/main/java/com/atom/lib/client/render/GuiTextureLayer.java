// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.renderpearl.api.pipeline.RenderPipeline;
import com.mojang.renderpearl.api.pipeline.ShaderType;
import com.mojang.renderpearl.api.pipeline.UniformType;
import com.mojang.renderpearl.api.pipeline.ColorTargetState;
import com.mojang.renderpearl.api.pipeline.BindGroupLayout;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.FilterMode;
import com.mojang.renderpearl.api.textures.GpuTexture;
import com.mojang.renderpearl.api.textures.GpuTextureView;
import io.github.humbleui.skija.Image;
import io.github.humbleui.types.Rect;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.renderer.state.gui.BlitRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import org.joml.Matrix3x2f;
import org.joml.Vector4f;
import static org.lwjgl.opengl.GL30C.*;

/**
 * A host-owned GPU surface for a Skija layer submitted to the 26.3 GUI.
 * Paint once per layer per frame. The texture must stay live until that frame's
 * GuiRenderer has consumed the submitted state.
 */
public final class GuiTextureLayer implements AutoCloseable {
    private static final RenderPipeline REPLACEMENT = replacementPipeline("gui_replacement", false);
    private static final RenderPipeline VULKAN_REPLACEMENT = replacementPipeline("gui_vulkan_replacement", true);

    private static RenderPipeline replacementPipeline(String name, boolean needsBackdrop) {
        var opaqueGui = RenderPipelines.GUI_OPAQUE_TEXTURED_BACKGROUND;
        var builder = RenderPipeline.builder()
                .withLocation(Identifier.fromNamespaceAndPath("atomlib", "pipeline/" + name))
                .withVertexShader(opaqueGui.getShaders().get(ShaderType.VERTEX))
                .withFragmentShader(Identifier.fromNamespaceAndPath("atomlib", "core/" + name))
                .withVertexBinding(0, opaqueGui.getVertexFormatBinding(0))
                .withPrimitiveTopology(opaqueGui.getPrimitiveTopology())
                .withColorTargetState(ColorTargetState.DEFAULT);
        opaqueGui.getBindGroupLayouts().forEach(builder::withBindGroupLayout);
        if (needsBackdrop) builder.withBindGroupLayout(
                BindGroupLayout.builder()
                        .withUniform("Sampler1", UniformType.COMBINED_IMAGE_SAMPLER)
                        .withUniform("Sampler2", UniformType.COMBINED_IMAGE_SAMPLER).build());
        return builder.build();
    }

    private final String label;
    private TextureTarget target;
    private VulkanGuiBackend vulkan;
    private GpuTexture input;
    private GpuTexture output;
    private GpuTexture blur;
    private GpuTextureView inputView;
    private GpuTextureView outputView;
    private GpuTextureView blurView;
    private VulkanGuiBackend.OutputSurface overlay;
    private VulkanGuiBackend.OutputSurface blurOverlay;
    private boolean replacementReserved;
    private GpuTexture replacementBaseHost;
    private long replacementBaseRevision;
    private boolean drewBlur;
    private boolean closed;

    public GuiTextureLayer(String label) {
        this.label = Objects.requireNonNull(label);
    }

    /** Paint in physical framebuffer coordinates and submit at the current GUI stratum. */
    public void submit(GuiRenderState state, BorrowedFramePainter painter) {
        Objects.requireNonNull(painter);
        if (reserve(state) == null) return;
        draw((canvas, frame) -> {
            canvas.clear(0);
            painter.paint(canvas, frame);
        });
    }

    /**
     * Reserve this stratum before GUI preparation. Clear or paint the returned
     * texture before its draw starts and keep it live until submission ends.
     */
    public GpuTextureView reserve(GuiRenderState state) {
        return reserve(state, RenderPipelines.GUI_TEXTURED_PREMULTIPLIED_ALPHA);
    }

    /** Replace already-composited RGBA, including visible RGB with zero host alpha. */
    public GpuTextureView reserveReplacement(GuiRenderState state) {
        return reserve(state, MinecraftRenderBridge.usesVulkan() ? VULKAN_REPLACEMENT : REPLACEMENT);
    }

    private GpuTextureView reserve(GuiRenderState state, RenderPipeline pipeline) {
        RenderSystem.assertOnRenderThread();
        SkijaRenderBridge.assertOutsideSkijaPass();
        Objects.requireNonNull(state);
        if (closed) throw new IllegalStateException("GUI texture layer is closed");
        replacementReserved = false;
        replacementBaseHost = null;
        var minecraft = Minecraft.getInstance();
        var main = minecraft.gameRenderer.mainRenderTarget();
        int width = main.width;
        int height = main.height;
        if (width <= 0 || height <= 0) return null;
        int scale = minecraft.getWindow().getGuiScale();
        boolean usesVulkan = MinecraftRenderBridge.usesVulkan();
        if (usesVulkan) {
            ensureVulkanTextures(width, height, pipeline == VULKAN_REPLACEMENT);
        } else if (target == null) {
            target = new TextureTarget(label, width, height, GpuFormat.RGBA8_UNORM, null);
        } else if (target.width != width || target.height != height) {
            MinecraftRenderBridge.releaseTargetIfOpen(target);
            target.resize(width, height);
        }

        // Vanilla's projection uses physical size / GUI scale, which can have a
        // fractional last GUI unit. Extend UV with the rounded quad so a visible
        // fragment still lands on its original pixel, including at odd sizes.
        int guiWidth = Math.ceilDiv(width, scale);
        int guiHeight = Math.ceilDiv(height, scale);
        float uRight = (float) (guiWidth * scale) / width;
        float vBottom = 1f - (float) (guiHeight * scale) / height;
        var sampler = RenderSystem.getSamplerCache().getClampToEdge(FilterMode.NEAREST);
        var view = usesVulkan ? outputView : target.getColorTextureView();
        var textures = pipeline == VULKAN_REPLACEMENT
                ? new TextureSetup(view, inputView, blurView, sampler, sampler, sampler)
                : TextureSetup.singleTexture(view, sampler);
        state.addGuiElement(new BlitRenderState(pipeline,
                textures, new Matrix3x2f(), 0, 0, guiWidth, guiHeight,
                0f, uRight, usesVulkan ? 0f : 1f, usesVulkan ? 1f - vBottom : vBottom, -1, null));
        replacementReserved = pipeline == VULKAN_REPLACEMENT;
        return view;
    }

    private void ensureVulkanTextures(int width, int height, boolean needsBackdrop) {
        var current = MinecraftRenderBridge.get().vulkan();
        if (vulkan != null && vulkan != current) dropVulkanTextures();
        vulkan = current;
        vulkan.beforeHostWork();
        var device = RenderSystem.getDevice();
        if (output != null && (output.getWidth(0) != width || output.getHeight(0) != height)) dropVulkanTextures();
        if (output == null) {
            output = vulkan.newOutput(label + " overlay", width, height);
            outputView = device.createTextureView(output);
            overlay = vulkan.wrapOutput(output);
        }
        if (needsBackdrop && input == null) {
            input = vulkan.newInput(label + " backdrop", width, height);
            inputView = device.createTextureView(input);
            blur = vulkan.newOutput(label + " blur", width, height);
            blurView = device.createTextureView(blur);
        }
        drewBlur = false;
    }

    /**
     * Opt in to batching this reserved Vulkan replacement layer's blur and ink paints.
     * Draws stay on distinct textures. The images are returned before this method completes.
     * Call after reservation and before native GUI consumption. Use {@link MinecraftRenderBridge#vanillaPass}
     * for intervening host work. Painters record Skija drawing without directly submitting or reading back
     * the context. Capture, raw context leases and other texture owners finish any pending group.
     */
    public void paintWithVulkanBatch(Runnable painter) {
        RenderSystem.assertOnRenderThread();
        SkijaRenderBridge.assertOutsideSkijaPass();
        Objects.requireNonNull(painter);
        if (closed) throw new IllegalStateException("GUI texture layer is closed");
        if (vulkan == null || blur == null) painter.run();
        else vulkan.paintWithBatch(label, blur, output, painter);
    }

    /**
     * Copies current host RGBA into this Vulkan replacement's input and captures
     * an independent, opaque Skija image from those same pixels. The caller
     * closes the image. Returns null without a matching Vulkan reservation.
     * Follow with prepareVulkanReplacementColor before drawing the ink.
     * Bracket any intervening native writes to main color in a new
     * {@link MinecraftRenderBridge#vanillaPass} call, even inside a callback
     * already passed to vanillaPass. This invalidates the saved host pixels.
     */
    public Image captureVulkanReplacementBase() {
        RenderSystem.assertOnRenderThread();
        SkijaRenderBridge.assertOutsideSkijaPass();
        if (closed) throw new IllegalStateException("GUI texture layer is closed");
        replacementBaseHost = null;
        if (!replacementReserved || input == null) return null;
        var main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        if (main.width != input.getWidth(0) || main.height != input.getHeight(0)) return null;
        var host = main.getColorTexture();
        Image captured = vulkan.captureReplacementBackdrop(host, input);
        replacementBaseRevision = vulkan.hostWorkRevision();
        replacementBaseHost = host;
        return captured;
    }

    /** Uses the captured RGBA only until the host texture or native work changes. */
    public void prepareVulkanReplacementColor() {
        RenderSystem.assertOnRenderThread();
        SkijaRenderBridge.assertOutsideSkijaPass();
        var host = replacementBaseHost;
        replacementBaseHost = null;
        if (host != null && replacementBaseRevision == vulkan.hostWorkRevision()
                && host == Minecraft.getInstance().gameRenderer.mainRenderTarget().getColorTexture()) {
            vulkan.beforeMainColorCopy(output, null);
            return;
        }
        copyMainColor();
    }

    /**
     * Copies main color and materializes its opaque RGB in the blur pass. The image is valid only
     * inside the painter and must not be retained. Call prepareVulkanReplacementColor next.
     * Returns false when this reservation cannot use the borrowed path.
     */
    public boolean drawVulkanBackdropFromMain(java.util.function.Function<Image, BorrowedFramePainter> painter) {
        return drawBorrowedBackdrop(null, painter);
    }

    /**
     * Same full-size image coordinate space as drawVulkanBackdropFromMain. The painter may only
     * read the declared source rectangle with nearest or strict linear sampling.
     */
    public boolean drawVulkanBackdropRegionFromMain(Rect sourceBounds,
                                                    java.util.function.Function<Image, BorrowedFramePainter> painter) {
        return drawBorrowedBackdrop(Objects.requireNonNull(sourceBounds), painter);
    }

    private boolean drawBorrowedBackdrop(Rect sourceBounds,
                                         java.util.function.Function<Image, BorrowedFramePainter> painter) {
        RenderSystem.assertOnRenderThread();
        SkijaRenderBridge.assertOutsideSkijaPass();
        Objects.requireNonNull(painter);
        if (closed) throw new IllegalStateException("GUI texture layer is closed");
        if (!replacementReserved || input == null || drewBlur) return false;
        var main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        if (main.width != input.getWidth(0) || main.height != input.getHeight(0)) return false;
        if (blurOverlay == null) blurOverlay = vulkan.wrapOutput(blur);
        var host = main.getColorTexture();
        if (!vulkan.drawBorrowedBackdrop(host, input, blur, blurOverlay, sourceBounds, painter)) return false;
        drewBlur = true;
        replacementBaseRevision = vulkan.hostWorkRevision();
        replacementBaseHost = host;
        return true;
    }

    /** Initialize a replacement pass with the host pixels under its reserved stratum. */
    public void copyMainColor() {
        RenderSystem.assertOnRenderThread();
        SkijaRenderBridge.assertOutsideSkijaPass();
        replacementBaseHost = null;
        var main = Minecraft.getInstance().gameRenderer.mainRenderTarget();
        if (vulkan != null) {
            vulkan.beforeMainColorCopy(output, input);
            if (input == null) throw new IllegalStateException("No Vulkan replacement layer is reserved");
            RenderSystem.getDevice().createCommandEncoder().copyTextureToTexture(main.getColorTexture(), input,
                    0, 0, 0, 0, 0, main.width, main.height);
            return;
        }
        var target = requireTarget();
        int read = glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
        int draw = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
        boolean scissor = glIsEnabled(GL_SCISSOR_TEST);
        try {
            glDisable(GL_SCISSOR_TEST);
            glBindFramebuffer(GL_READ_FRAMEBUFFER, MinecraftRenderBridge.framebuffer(main).framebuffer());
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, MinecraftRenderBridge.framebuffer(target).framebuffer());
            glBlitFramebuffer(0, 0, main.width, main.height, 0, 0, target.width, target.height,
                    GL_COLOR_BUFFER_BIT, GL_NEAREST);
        } finally {
            glBindFramebuffer(GL_READ_FRAMEBUFFER, read);
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, draw);
            if (scissor) glEnable(GL_SCISSOR_TEST);
        }
    }

    public void clear() {
        RenderSystem.assertOnRenderThread();
        SkijaRenderBridge.assertOutsideSkijaPass();
        if (vulkan != null) vulkan.beforeHostWork();
        RenderSystem.getDevice().createCommandEncoder().clearColorTexture(
                vulkan == null ? requireTarget().getColorTexture() : output, new Vector4f(0, 0, 0, 0));
    }

    /** Paint into the reserved texture before vanilla samples it. */
    public void draw(BorrowedFramePainter painter) {
        Objects.requireNonNull(painter);
        if (vulkan == null) MinecraftRenderBridge.get().drawFrame(requireTarget(), painter);
        else {
            if (blur != null && !drewBlur) {
                vulkan.beforeHostWork();
                RenderSystem.getDevice().createCommandEncoder().clearColorTexture(blur, new Vector4f(0, 0, 0, 0));
            }
            vulkan.draw(output, overlay, painter);
        }
    }

    /** Paint an RGB-only effect below Skija ink while keeping the original host alpha. */
    public void drawVulkanBackdrop(BorrowedFramePainter painter) {
        if (vulkan == null || blur == null) throw new IllegalStateException("No Vulkan replacement layer is reserved");
        if (blurOverlay == null) blurOverlay = vulkan.wrapOutput(blur);
        vulkan.draw(blur, blurOverlay, Objects.requireNonNull(painter), !drewBlur);
        drewBlur = true;
    }

    private TextureTarget requireTarget() {
        if (target == null) throw new IllegalStateException("No GUI texture layer is reserved");
        return target;
    }

    /** Close after the last submitted frame has been consumed. */
    @Override
    public void close() {
        RenderSystem.assertOnRenderThread();
        SkijaRenderBridge.assertOutsideSkijaPass();
        if (closed) return;
        if (vulkan != null) dropVulkanTextures();
        if (target != null) {
            MinecraftRenderBridge.releaseTargetIfOpen(target);
            target.destroyBuffers();
            target = null;
        }
        closed = true;
    }

    private void dropVulkanTextures() {
        replacementBaseHost = null;
        vulkan.drain();
        if (overlay != null) overlay.close();
        if (blurOverlay != null) blurOverlay.close();
        if (outputView != null) outputView.close();
        if (output != null) output.close();
        if (inputView != null) inputView.close();
        if (input != null) input.close();
        if (blurView != null) blurView.close();
        if (blur != null) blur.close();
        overlay = null;
        blurOverlay = null;
        outputView = null;
        output = null;
        inputView = null;
        input = null;
        blurView = null;
        blur = null;
    }
}
