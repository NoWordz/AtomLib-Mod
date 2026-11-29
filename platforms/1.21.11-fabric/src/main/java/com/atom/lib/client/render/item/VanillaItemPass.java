// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render.item;

import static org.lwjgl.opengl.GL33C.*;

import com.atom.lib.mixin.client.GlItemCommandEncoderAccess;
import com.atom.lib.mixin.client.GuiItemRendererAccess;
import com.mojang.blaze3d.ProjectionType;
import com.mojang.blaze3d.opengl.GlCommandEncoder;
import com.mojang.blaze3d.opengl.GlDevice;
import com.mojang.blaze3d.opengl.GlProgram;
import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.pipeline.TextureTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.gui.render.state.GuiRenderState;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.client.renderer.SubmitNodeStorage;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.item.TrackingItemStackRenderState;
import net.minecraft.client.renderer.rendertype.RenderType;
import net.minecraft.client.renderer.rendertype.RenderTypes;

/** Runs the vanilla GUI model pass against a private color/depth target. */
final class VanillaItemPass implements AutoCloseable {
    private final LinkedHashMap<RenderType, ByteBufferBuilder> fixedBuffers = new LinkedHashMap<>();
    private final ByteBufferBuilder vertices = new ByteBufferBuilder(1536);
    private final ByteBufferBuilder crumblingVertices = new ByteBufferBuilder(256);
    private final FeatureRenderDispatcher features;
    private final GuiRenderer renderer;
    private final GuiItemRendererAccess itemRenderer;
    private TextureTarget target;

    VanillaItemPass() {
        var minecraft = Minecraft.getInstance();
        // Keep the vanilla item-sheet and glint flush order while isolating mesh submissions from the host.
        List.of(Sheets.solidBlockSheet(), Sheets.cutoutBlockSheet(), Sheets.translucentItemSheet(),
                Sheets.translucentBlockItemSheet(), Sheets.shieldSheet(), Sheets.bedSheet(),
                Sheets.shulkerBoxSheet(), Sheets.signSheet(), Sheets.hangingSignSheet(), Sheets.chestSheet(),
                RenderTypes.armorEntityGlint(), RenderTypes.glint(), RenderTypes.glintTranslucent(),
                RenderTypes.entityGlint()).forEach(type -> fixedBuffers.put(type, new ByteBufferBuilder(256)));
        var buffers = MultiBufferSource.immediateWithBuffers(fixedBuffers, vertices);
        var submissions = new SubmitNodeStorage();
        features = new FeatureRenderDispatcher(submissions, minecraft.getBlockRenderer(), buffers,
                minecraft.getAtlasManager(), minecraft.renderBuffers().outlineBufferSource(),
                MultiBufferSource.immediate(crumblingVertices), minecraft.font);
        renderer = new GuiRenderer(new GuiRenderState(), buffers, submissions, features, List.of());
        itemRenderer = (GuiItemRendererAccess) renderer;
    }

    void draw(List<ItemIconAtlas.Tile> tiles, Map<String, TrackingItemStackRenderState> models, int width, int height, boolean full) {
        var device = (GlDevice) RenderSystem.getDevice();
        var encoder = (GlCommandEncoder) device.createCommandEncoder();
        int atlasFramebuffer = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
        var previousColor = RenderSystem.outputColorTextureOverride;
        var previousDepth = RenderSystem.outputDepthTextureOverride;
        var previousProjection = RenderSystem.getProjectionMatrixBuffer();
        var previousProjectionType = RenderSystem.getProjectionType();
        var scissor = RenderSystem.getScissorStateForRenderTypeDraws();
        boolean hadScissor = scissor.enabled();
        int scissorX = scissor.x(), scissorY = scissor.y(), scissorWidth = scissor.width(), scissorHeight = scissor.height();
        var modelView = RenderSystem.getModelViewStack();

        // ItemIconAtlas restores GL driver state. Snapshot the separate Blaze3D caches and
        // reunite them with the driver while issuing commands through Minecraft's GL encoder.
        try (var cache = new ItemRenderState(RenderSystem.class, GlStateManager.class, GlProgram.class)) {
            modelView.pushMatrix();
            try {
                glBindFramebuffer(GL_READ_FRAMEBUFFER, GlStateManager.getFrameBuffer(GL_READ_FRAMEBUFFER));
                glBindFramebuffer(GL_DRAW_FRAMEBUFFER, GlStateManager.getFrameBuffer(GL_DRAW_FRAMEBUFFER));
                modelView.identity();
                ensureTarget(width, height);
                encoder.clearColorAndDepthTextures(target.getColorTexture(), 0, target.getDepthTexture(), 1.0);
                RenderSystem.outputColorTextureOverride = target.getColorTextureView();
                RenderSystem.outputDepthTextureOverride = target.getDepthTextureView();
                RenderSystem.setProjectionMatrix(itemRenderer.atomlib$itemProjection().getBuffer(width, height),
                        ProjectionType.ORTHOGRAPHIC);

                var pose = new PoseStack();
                for (var tile : tiles) {
                    if (tile.empty()) continue;
                    try {
                        itemRenderer.atomlib$renderItemToAtlas(models.get(tile.key()), pose, tile.x(), tile.y(), tile.size());
                    } catch (RuntimeException | Error failure) {
                        throw new IllegalStateException("Native item icon failed [1.21.11-fabric] key=" + tile.key(), failure);
                    }
                }
                features.endFrame();
                copyToAtlas(device, atlasFramebuffer, width, height, full, tiles);
            } finally {
                modelView.popMatrix();
                RenderSystem.outputColorTextureOverride = previousColor;
                RenderSystem.outputDepthTextureOverride = previousDepth;
                RenderSystem.setProjectionMatrix(previousProjection, previousProjectionType);
                if (hadScissor) {
                    RenderSystem.enableScissorForRenderTypeDraws(scissorX, scissorY, scissorWidth, scissorHeight);
                } else {
                    RenderSystem.disableScissorForRenderTypeDraws();
                }
                // The next host pass must rebind its program and upload its own uniforms.
                ((GlItemCommandEncoderAccess) encoder).atomlib$setLastProgram(null);
                glBindFramebuffer(GL_DRAW_FRAMEBUFFER, atlasFramebuffer);
            }
        }
    }

    private void ensureTarget(int width, int height) {
        if (target == null) {
            target = new TextureTarget("AtomLib vanilla items", width, height, true);
        } else if (target.width != width || target.height != height) {
            target.resize(width, height);
        }
        itemRenderer.atomlib$setItemAtlas(target.getColorTexture());
    }

    private void copyToAtlas(GlDevice device, int atlasFramebuffer, int width, int height,
                             boolean full, List<ItemIconAtlas.Tile> tiles) {
        var color = (GlTexture) target.getColorTexture();
        int source = color.getFbo(device.directStateAccess(), target.getDepthTexture());
        glBindFramebuffer(GL_READ_FRAMEBUFFER, source);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, atlasFramebuffer);
        glDisable(GL_SCISSOR_TEST);
        glDisable(GL_FRAMEBUFFER_SRGB);
        if (full) {
            glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, GL_COLOR_BUFFER_BIT, GL_NEAREST);
            return;
        }
        for (var tile : tiles) {
            if (tile.empty()) continue;
            int x = tile.x(), y = height - tile.y() - tile.size();
            int right = x + tile.size(), top = y + tile.size();
            glBlitFramebuffer(x, y, right, top, x, y, right, top, GL_COLOR_BUFFER_BIT, GL_NEAREST);
        }
    }

    @Override public void close() {
        itemRenderer.atomlib$setItemAtlas(null);
        try (renderer; features; vertices; crumblingVertices) {
            if (target != null) target.destroyBuffers();
        } finally {
            fixedBuffers.values().forEach(ByteBufferBuilder::close);
        }
    }
}
