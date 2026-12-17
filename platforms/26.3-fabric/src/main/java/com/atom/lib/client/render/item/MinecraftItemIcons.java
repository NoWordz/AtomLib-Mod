// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render.item;

import com.atom.lib.client.render.MinecraftRenderBridge;
import com.atom.lib.client.render.SkijaRenderBridge;
import com.mojang.blaze3d.systems.RenderSystem;
import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.item.TrackingItemStackRenderState;
import net.minecraft.server.packs.resources.ReloadableResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.item.ItemDisplayContext;

/** Render-thread item icons for synchronous Skija composition. */
public final class MinecraftItemIcons implements AutoCloseable {
    private static boolean reloadHook;
    private final ItemIconAtlas atlas;
    private final VulkanItemAtlas vulkanAtlas;
    private VanillaItemPass pass;
    private WeakReference<ClientLevel> lastLevel = new WeakReference<>(null);
    private Object levelKey = new Object();

    public MinecraftItemIcons(SkijaRenderBridge bridge) {
        RenderSystem.assertOnRenderThread();
        SkijaRenderBridge.assertOutsideSkijaPass();
        boolean usesVulkan = MinecraftRenderBridge.usesVulkan();
        atlas = usesVulkan ? null : new ItemIconAtlas(bridge);
        vulkanAtlas = usesVulkan ? new VulkanItemAtlas() : null;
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
        for (var request : requests) {
            var stack = request.stack();
            var model = new TrackingItemStackRenderState();
            if (models.putIfAbsent(request.key(), model) != null) {
                throw new IllegalArgumentException("Duplicate item icon key: " + request.key());
            }
            client.getItemModelResolver().updateForTopItem(model, stack, ItemDisplayContext.GUI, client.level, client.player, 0);
            // Follow the vanilla GUI atlas identity rule. Glint always keeps its clock.
            staticBatch &= !model.isAnimated() && !model.isOversizedInGui() && !stack.hasFoil();
            identities.add(model.getModelIdentity());
            entries.add(new ItemIconAtlas.Entry(request.key(), request.pixelSize(), stack.isEmpty()));
        }
        Object batch = staticBatch ? List.copyOf(identities) : null;
        if (vulkanAtlas != null) {
            if (pass == null) pass = new VanillaItemPass();
            return vulkanAtlas.prepare(entries, frameId, batch, pass, models);
        }
        return atlas.prepare(entries, frameId, batch, borrowInFrame,
                (tiles, width, height) -> draw(tiles, models, height));
    }

    private void draw(List<ItemIconAtlas.Tile> tiles, Map<String, TrackingItemStackRenderState> models, int height) {
        try {
            if (pass == null) pass = new VanillaItemPass();
            pass.draw(tiles, models, height);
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
            if (vulkanAtlas != null) vulkanAtlas.invalidate();
            else atlas.invalidate();
        } finally {
            closePass();
        }
    }

    @Override public void close() {
        RenderSystem.assertOnRenderThread();
        try {
            if (vulkanAtlas != null) vulkanAtlas.close();
            else atlas.close();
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
