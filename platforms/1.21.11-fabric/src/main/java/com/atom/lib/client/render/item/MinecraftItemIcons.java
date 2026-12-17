// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render.item;

import com.atom.lib.client.render.MinecraftRenderBridge;
import com.atom.lib.client.render.SkijaRenderBridge;
import com.atom.lib.mixin.client.ItemModelStateAccess;
import com.mojang.blaze3d.shaders.UniformType;
import com.mojang.blaze3d.systems.RenderSystem;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.item.TrackingItemStackRenderState;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.Sheets;
import net.minecraft.server.packs.resources.ReloadableResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.item.ItemDisplayContext;

/** Render-thread item icons for synchronous Skija composition. */
public final class MinecraftItemIcons implements AutoCloseable {
    private static boolean reloadHook;
    private final ItemIconAtlas atlas;
    private VanillaItemPass pass;
    private WeakReference<ClientLevel> lastLevel = new WeakReference<>(null);
    private Object levelKey = new Object();

    public MinecraftItemIcons(SkijaRenderBridge bridge) {
        RenderSystem.assertOnRenderThread();
        SkijaRenderBridge.assertOutsideSkijaPass();
        atlas = new ItemIconAtlas(bridge);
        ensureReloadHook();
    }

    /** One client listener, also used when a host never requests an item icon. */
    public static void ensureReloadHook() {
        RenderSystem.assertOnRenderThread();
        if (!reloadHook) {
            var manager = (ReloadableResourceManager) Minecraft.getInstance().getResourceManager();
            manager.registerReloadListener((ResourceManagerReloadListener) resources -> MinecraftRenderBridge.invalidateIfOpen());
            reloadHook = true;
        }
    }

    public static int pixels(float logicalSize, float pixelsPerUnit) {
        return ItemIconAtlas.pixels(logicalSize, pixelsPerUnit);
    }

    /** Prepare outside Skija and any open Minecraft render pass. Close the frame after drawing. */
    public ItemIconFrame prepare(List<ItemIconRequest> requests, long frameId) {
        return prepare(requests, frameId, false);
    }

    public ItemIconFrame prepareForSkijaFrame(List<ItemIconRequest> requests, long frameId) {
        return prepare(requests, frameId, true);
    }

    private ItemIconFrame prepare(List<ItemIconRequest> requests, long frameId, boolean borrowInFrame) {
        RenderSystem.assertOnRenderThread();
        SkijaRenderBridge.assertOutsideSkijaPass();
        requests = List.copyOf(requests);
        var client = Minecraft.getInstance();
        Map<String, TrackingItemStackRenderState> models = new LinkedHashMap<>();
        List<ItemIconAtlas.Entry> entries = new ArrayList<>();
        List<Object> identities = new ArrayList<>();
        if (lastLevel.get() != client.level) {
            lastLevel = new WeakReference<>(client.level);
            levelKey = new Object();
        }
        identities.add(levelKey);
        boolean staticBatch = true;
        boolean vanillaModels = true;
        int textureUnits = 0, uniformBindings = 0;
        for (var request : requests) {
            var stack = request.stack();
            var model = new TrackingItemStackRenderState();
            if (models.putIfAbsent(request.key(), model) != null) {
                throw new IllegalArgumentException("Duplicate item icon key: " + request.key());
            }
            client.getItemModelResolver().updateForTopItem(model, stack, ItemDisplayContext.GUI, client.level, client.player, 0);
            // Follow the vanilla GUI atlas identity rule. Glint always keeps its clock.
            staticBatch &= !model.isAnimated() && !model.isOversizedInGui() && !stack.hasFoil();
            if (staticBatch && vanillaModels) {
                var bindings = vanillaBindings(model);
                vanillaModels = bindings != null
                        && "minecraft".equals(BuiltInRegistries.ITEM.getKey(stack.getItem()).getNamespace());
                if (vanillaModels) {
                    textureUnits = Math.max(textureUnits, bindings.textureUnits());
                    uniformBindings = Math.max(uniformBindings, bindings.uniformBuffers());
                }
            }
            identities.add(model.getModelIdentity());
            entries.add(new ItemIconAtlas.Entry(request.key(), request.pixelSize(), stack.isEmpty()));
        }
        if (staticBatch && vanillaModels) {
            return atlas.prepareVanillaModels(entries, frameId, identities, textureUnits, uniformBindings, borrowInFrame,
                    (tiles, width, height, full) -> draw(tiles, models, width, height, full));
        }
        return atlas.prepare(entries, frameId, staticBatch ? identities : null,
                (tiles, width, height) -> draw(tiles, models, width, height, true));
    }

    private record ShaderBindings(int textureUnits, int uniformBuffers) {}

    private static ShaderBindings vanillaBindings(TrackingItemStackRenderState model) {
        var state = (ItemModelStateAccess) model;
        var layers = state.atomlib$layers();
        int textureUnits = 0, uniformBuffers = 0;
        for (int i = 0; i < state.atomlib$activeLayerCount(); i++) {
            var layer = (ItemModelStateAccess.Layer) layers[i];
            if (layer.atomlib$specialRenderer() != null || layer.atomlib$foilType() != ItemStackRenderState.FoilType.NONE) {
                return null;
            }
            var type = layer.atomlib$renderType();
            if (type == null) continue;
            if (type != Sheets.solidBlockSheet() && type != Sheets.cutoutBlockSheet()
                    && type != Sheets.translucentItemSheet() && type != Sheets.translucentBlockItemSheet()) {
                return null;
            }
            var pipeline = type.pipeline();
            // Link-time built-ins may be active without a pipeline declaration.
            // 1.21.11 adds at most Projection, Lighting, Fog and Globals.
            int samplers = pipeline.getSamplers().size(), buffers = 4;
            // GlProgram.setupUniforms gives both samplers and texture buffers consecutive units.
            for (var uniform : pipeline.getUniforms()) {
                if (uniform.type() == UniformType.TEXEL_BUFFER) samplers++;
                if (uniform.type() == UniformType.UNIFORM_BUFFER) buffers++;
            }
            textureUnits = Math.max(textureUnits, samplers);
            uniformBuffers = Math.max(uniformBuffers, buffers);
        }
        return new ShaderBindings(textureUnits, uniformBuffers);
    }

    private void draw(List<ItemIconAtlas.Tile> tiles, Map<String, TrackingItemStackRenderState> models, int width, int height, boolean full) {
        try {
            if (pass == null) pass = new VanillaItemPass();
            pass.draw(tiles, models, width, height, full);
        } catch (RuntimeException | Error failure) {
            try {
                closePass();
            } catch (RuntimeException | Error cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    public void invalidate() {
        RenderSystem.assertOnRenderThread();
        try {
            atlas.invalidate();
        } finally {
            closePass();
        }
    }

    @Override public void close() {
        RenderSystem.assertOnRenderThread();
        try {
            atlas.close();
        } finally {
            closePass();
        }
    }

    private void closePass() {
        VanillaItemPass current = pass;
        pass = null;
        if (current != null) current.close();
    }
}
