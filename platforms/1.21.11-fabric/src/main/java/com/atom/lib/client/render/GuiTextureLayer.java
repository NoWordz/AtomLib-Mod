// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.platform.DepthTestFunction;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.FilterMode;
import com.mojang.blaze3d.textures.GpuTextureView;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.TextureSetup;
import net.minecraft.client.gui.render.state.BlitRenderState;
import net.minecraft.client.gui.render.state.GuiRenderState;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import org.joml.Matrix3x2f;
import static org.lwjgl.opengl.GL30C.*;

/**
 * A host-owned GPU surface for a Skija layer submitted to the 1.21.11 GUI.
 * Paint once per layer per frame. The texture must stay live until that frame's
 * GuiRenderer has consumed the submitted state.
 */
public final class GuiTextureLayer implements AutoCloseable {
    private static final RenderPipeline REPLACEMENT = RenderPipeline.builder()
            .withLocation(Identifier.fromNamespaceAndPath("atomlib", "pipeline/gui_replacement"))
            .withVertexShader(RenderPipelines.GUI_OPAQUE_TEXTURED_BACKGROUND.getVertexShader())
            .withFragmentShader(Identifier.fromNamespaceAndPath("atomlib", "core/gui_replacement"))
            .withSampler("Sampler0")
            .withUniform("DynamicTransforms", UniformType.UNIFORM_BUFFER)
            .withUniform("Projection", UniformType.UNIFORM_BUFFER)
            .withVertexFormat(RenderPipelines.GUI_OPAQUE_TEXTURED_BACKGROUND.getVertexFormat(),
                    RenderPipelines.GUI_OPAQUE_TEXTURED_BACKGROUND.getVertexFormatMode())
            .withDepthTestFunction(DepthTestFunction.NO_DEPTH_TEST)
            .withDepthWrite(false)
            .withoutBlend()
            .build();

    private final String label;
    private TextureTarget target;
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
        return reserve(state, REPLACEMENT);
    }

    private GpuTextureView reserve(GuiRenderState state, RenderPipeline pipeline) {
        RenderSystem.assertOnRenderThread();
        SkijaRenderBridge.assertOutsideSkijaPass();
        Objects.requireNonNull(state);
        if (closed) throw new IllegalStateException("GUI texture layer is closed");
        var minecraft = Minecraft.getInstance();
        var main = minecraft.getMainRenderTarget();
        int width = main.width;
        int height = main.height;
        if (width <= 0 || height <= 0) return null;
        int scale = minecraft.getWindow().getGuiScale();
        if (target == null) {
            target = new TextureTarget(label, width, height, false);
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
        var view = target.getColorTextureView();
        var textures = TextureSetup.singleTexture(view, sampler);
        state.submitGuiElement(new BlitRenderState(pipeline,
                textures, new Matrix3x2f(), 0, 0, guiWidth, guiHeight,
                0f, uRight, 1f, vBottom, -1, null));
        return view;
    }

    /** Initialize a replacement pass with the host pixels under its reserved stratum. */
    public void copyMainColor() {
        RenderSystem.assertOnRenderThread();
        SkijaRenderBridge.assertOutsideSkijaPass();
        var target = requireTarget();
        var main = Minecraft.getInstance().getMainRenderTarget();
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
        RenderSystem.getDevice().createCommandEncoder().clearColorTexture(requireTarget().getColorTexture(), 0);
    }

    /** Paint into the reserved texture before vanilla samples it. */
    public void draw(BorrowedFramePainter painter) {
        MinecraftRenderBridge.get().drawFrame(requireTarget(), Objects.requireNonNull(painter));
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
        if (target != null) {
            MinecraftRenderBridge.releaseTargetIfOpen(target);
            target.destroyBuffers();
            target = null;
        }
        closed = true;
    }
}
