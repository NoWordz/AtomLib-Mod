// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render.item;

import static org.lwjgl.opengl.GL33C.*;

import com.atom.lib.client.render.OpenGlAccess;
import com.atom.lib.mixin.client.GuiItemAtlasAccess;
import com.mojang.blaze3d.opengl.GlProgram;
import com.mojang.blaze3d.opengl.GlStateManager;
import com.mojang.blaze3d.opengl.GlTexture;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.render.GuiItemAtlas;
import net.minecraft.client.renderer.RenderBuffers;
import net.minecraft.client.renderer.feature.FeatureRenderDispatcher;
import net.minecraft.client.renderer.item.TrackingItemStackRenderState;

/** Runs the vanilla GUI atlas pass and copies each tile into AtomLib's atlas. */
final class VanillaItemPass implements AutoCloseable {
    private final RenderBuffers buffers = new RenderBuffers(1);
    private final FeatureRenderDispatcher features;
    private GuiItemAtlas scratch;

    VanillaItemPass() {
        var minecraft = Minecraft.getInstance();
        features = new FeatureRenderDispatcher(buffers, minecraft.getModelManager(),
                minecraft.getAtlasManager(), minecraft.font, minecraft.gameRenderer.gameRenderState());
    }

    void draw(List<ItemIconAtlas.Tile> tiles, Map<String, TrackingItemStackRenderState> models, int height) {
        int destination = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
        var color = RenderSystem.outputColorTextureOverride;
        var depth = RenderSystem.outputDepthTextureOverride;
        var projection = RenderSystem.getProjectionMatrixBuffer();
        var projectionType = RenderSystem.getProjectionType();
        var scissor = RenderSystem.getScissorStateForRenderTypeDraws();
        boolean hadScissor = scissor.enabled();
        int scissorX = scissor.x(), scissorY = scissor.y(), scissorWidth = scissor.width(), scissorHeight = scissor.height();
        var modelView = RenderSystem.getModelViewStack();

        // The caller owns the actual GL state. Keep the separate game caches in
        // sync while the game encoder is active and restore them before returning.
        try (var cache = new ItemRenderState(RenderSystem.class, GlStateManager.class, GlProgram.class)) {
            modelView.pushMatrix();
            try {
                glBindFramebuffer(GL_READ_FRAMEBUFFER, GlStateManager.getFrameBuffer(GL_READ_FRAMEBUFFER));
                glBindFramebuffer(GL_DRAW_FRAMEBUFFER, GlStateManager.getFrameBuffer(GL_DRAW_FRAMEBUFFER));
                modelView.identity();
                for (var tile : tiles) {
                    if (!tile.empty()) drawTile(tile, models.get(tile.key()), destination, height);
                }
                buffers.endFrame();
            } finally {
                modelView.popMatrix();
                RenderSystem.outputColorTextureOverride = color;
                RenderSystem.outputDepthTextureOverride = depth;
                RenderSystem.setProjectionMatrix(projection, projectionType);
                if (hadScissor) {
                    RenderSystem.enableScissorForRenderTypeDraws(scissorX, scissorY, scissorWidth, scissorHeight);
                } else {
                    RenderSystem.disableScissorForRenderTypeDraws();
                }
                OpenGlAccess.invalidateEncoderState();
                glBindFramebuffer(GL_DRAW_FRAMEBUFFER, destination);
            }
        }
    }

    private void drawTile(ItemIconAtlas.Tile tile, TrackingItemStackRenderState model, int destination, int height) {
        var atlas = drawNativeTile(tile, model);
        int size = tile.size();
        int read = glGetInteger(GL_READ_FRAMEBUFFER_BINDING);
        int draw = glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);
        boolean srgb = glIsEnabled(GL_FRAMEBUFFER_SRGB);
        boolean scissor = glIsEnabled(GL_SCISSOR_TEST);
        try {
            int source = OpenGlAccess.framebuffer((GlTexture) atlas.atomlib$colorTexture(), atlas.atomlib$depthTexture());
            glBindFramebuffer(GL_READ_FRAMEBUFFER, source);
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, destination);
            glDisable(GL_SCISSOR_TEST);
            glDisable(GL_FRAMEBUFFER_SRGB);
            int x = tile.x(), y = height - tile.y() - size;
            glBlitFramebuffer(0, 0, size, size, x, y, x + size, y + size, GL_COLOR_BUFFER_BIT, GL_NEAREST);
        } finally {
            glBindFramebuffer(GL_READ_FRAMEBUFFER, read);
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, draw);
            if (srgb) glEnable(GL_FRAMEBUFFER_SRGB);
            if (scissor) glEnable(GL_SCISSOR_TEST);
        }
    }

    void drawVulkan(List<ItemIconAtlas.Tile> tiles, Map<String, TrackingItemStackRenderState> models,
                    GpuTexture destination) {
        var projection = RenderSystem.getProjectionMatrixBuffer();
        var projectionType = RenderSystem.getProjectionType();
        var color = RenderSystem.outputColorTextureOverride;
        var depth = RenderSystem.outputDepthTextureOverride;
        var scissor = RenderSystem.getScissorStateForRenderTypeDraws();
        boolean hadScissor = scissor.enabled();
        int scissorX = scissor.x(), scissorY = scissor.y(), scissorWidth = scissor.width(), scissorHeight = scissor.height();
        var modelView = RenderSystem.getModelViewStack();
        modelView.pushMatrix();
        try {
            modelView.identity();
            var encoder = RenderSystem.getDevice().createCommandEncoder();
            encoder.clearColorTexture(destination, new org.joml.Vector4f(0, 0, 0, 0));
            for (var tile : tiles) {
                if (tile.empty()) continue;
                var atlas = drawNativeTile(tile, models.get(tile.key()));
                int size = tile.size();
                encoder.copyTextureToTexture(atlas.atomlib$colorTexture(), destination, 0, tile.x(),
                        destination.getHeight(0) - tile.y() - size, 0, 0, size, size);
            }
            buffers.endFrame();
        } finally {
            modelView.popMatrix();
            RenderSystem.outputColorTextureOverride = color;
            RenderSystem.outputDepthTextureOverride = depth;
            RenderSystem.setProjectionMatrix(projection, projectionType);
            if (hadScissor) {
                RenderSystem.enableScissorForRenderTypeDraws(scissorX, scissorY, scissorWidth, scissorHeight);
            } else RenderSystem.disableScissorForRenderTypeDraws();
        }
    }

    private GuiItemAtlasAccess drawNativeTile(ItemIconAtlas.Tile tile, TrackingItemStackRenderState model) {
        int size = tile.size();
        if (scratch == null || scratch.textureSize() != size) {
            closeScratch();
            scratch = new GuiItemAtlas(features, size, size);
        }
        var atlas = (GuiItemAtlasAccess) scratch;
        try {
            // Render fresh vanilla pixels so glint and other animated models keep the game's clock.
            atlas.atomlib$drawToSlot(0, 0, true, model);
        } catch (RuntimeException | Error failure) {
            throw new IllegalStateException("Native item icon failed [26.2-fabric] key=" + tile.key(), failure);
        }
        return atlas;
    }

    private void closeScratch() {
        GuiItemAtlas current = scratch;
        scratch = null;
        if (current != null) current.close();
    }

    @Override public void close() {
        try (buffers; features) {
            closeScratch();
        }
    }
}
