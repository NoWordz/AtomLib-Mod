// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.mojang.renderpearl.api.textures.GpuTexture;
import io.github.humbleui.skija.ColorAlphaType;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.SurfaceOrigin;

/** Copies Minecraft textures into independent Skija GPU images on the render thread. */
public final class VulkanTextureSnapshots {
    private VulkanTextureSnapshots() {}

    /** Snapshot of color rendered by the vanilla item pass, in visual row order. */
    public static Image itemAtlas(GpuTexture atlas) {
        return MinecraftRenderBridge.get().vulkan().capture(atlas, ColorAlphaType.PREMUL);
    }

    /** Snapshot of mip zero of an uploaded GUI sprite atlas, in atlas UV order. */
    public static Image spriteAtlas(GpuTexture atlas) {
        return MinecraftRenderBridge.get().vulkan().capture(atlas, ColorAlphaType.UNPREMUL, SurfaceOrigin.TOP_LEFT);
    }
}
