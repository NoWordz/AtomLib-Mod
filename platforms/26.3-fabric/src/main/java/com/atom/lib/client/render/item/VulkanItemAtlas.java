// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render.item;

import com.atom.lib.client.render.MinecraftRenderBridge;
import com.atom.lib.client.render.VulkanTextureSnapshots;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.GpuTexture;
import io.github.humbleui.skija.Image;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.client.renderer.item.TrackingItemStackRenderState;

/** Packs native GUI icons, then gives Skija an independent GPU image. */
final class VulkanItemAtlas implements AutoCloseable {
    private record Batch(List<ItemIconAtlas.Entry> entries, Object models, List<ItemIconAtlas.Tile> tiles) {}

    private GpuTexture texture;
    private Image image;
    private Batch cached;
    private ItemIconFrame active;
    private long lastFrame = Long.MIN_VALUE;
    private boolean closed;

    ItemIconFrame prepare(List<ItemIconAtlas.Entry> entries, long frame, Object modelsKey, VanillaItemPass pass,
                          Map<String, TrackingItemStackRenderState> models) {
        check();
        if (active != null) throw new IllegalStateException("Close the previous ItemIconFrame before preparing another");
        if (frame <= lastFrame) throw new IllegalArgumentException("Item icon frame IDs must increase");
        lastFrame = frame;
        if (cached != null && cached.models().equals(modelsKey) && cached.entries().equals(entries)) {
            return lease(image, cached.tiles(), cached);
        }
        if (image != null) {
            image.close();
            image = null;
        }
        cached = null;
        int count = 0;
        int size = 1;
        for (var entry : entries) {
            if (entry.empty()) continue;
            count++;
            size = Math.max(size, entry.pixelSize());
        }
        int cell = size + 4;
        int columns = Math.max(1, (int) Math.ceil(Math.sqrt(count)));
        int rows = Math.max(1, Math.ceilDiv(count, columns));
        int maximum = RenderSystem.getDevice().getDeviceInfo().limits().maxTextureSizeForFormat(GpuFormat.RGBA8_UNORM);
        if (size > maximum - 4 || (long) columns * cell > maximum || (long) rows * cell > maximum) {
            throw new IllegalArgumentException("Visible Vulkan item icon batch exceeds texture capacity");
        }
        List<ItemIconAtlas.Tile> tiles = new ArrayList<>(entries.size());
        int index = 0;
        for (var entry : entries) {
            int slot = entry.empty() ? 0 : index++;
            tiles.add(new ItemIconAtlas.Tile(entry.key(), slot % columns * cell + 2,
                    slot / columns * cell + 2, entry.pixelSize(), entry.empty()));
        }
        if (count == 0) return lease(null, tiles, null);
        MinecraftRenderBridge.get().vanillaPass(() -> {
            ensureSize(columns * cell, rows * cell);
            pass.drawVulkan(tiles, models, texture);
        });
        image = VulkanTextureSnapshots.itemAtlas(texture);
        if (modelsKey != null) cached = new Batch(List.copyOf(entries), modelsKey, List.copyOf(tiles));
        return lease(image, tiles, cached);
    }

    private ItemIconFrame lease(Image content, List<ItemIconAtlas.Tile> tiles, Object key) {
        active = new ItemIconFrame(content, tiles, key, this::check, () -> active = null);
        return active;
    }

    private void ensureSize(int width, int height) {
        if (texture != null && texture.getWidth(0) >= width && texture.getHeight(0) >= height) return;
        var replacement = RenderSystem.getDevice().createTexture("AtomLib item atlas",
                GpuTexture.USAGE_COPY_SRC | GpuTexture.USAGE_COPY_DST | GpuTexture.USAGE_RENDER_ATTACHMENT,
                GpuFormat.RGBA8_UNORM, width, height, 1, 1);
        if (texture != null) texture.close(); // Blaze3D defers its GPU destruction.
        texture = replacement;
    }

    private void check() {
        RenderSystem.assertOnRenderThread();
        if (closed) throw new IllegalStateException("Vulkan item atlas is closed");
    }

    void invalidate() {
        check();
        if (active != null) active.close();
        cached = null;
        if (image != null) {
            image.close();
            image = null;
        }
        if (texture != null) {
            texture.close();
            texture = null;
        }
    }

    @Override
    public void close() {
        if (closed) return;
        invalidate();
        closed = true;
    }
}
