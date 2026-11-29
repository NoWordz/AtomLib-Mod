// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.mixin.client;

import com.mojang.blaze3d.textures.GpuTexture;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.CachedOrthoProjectionMatrixBuffer;
import net.minecraft.client.renderer.item.TrackingItemStackRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(GuiRenderer.class)
public interface GuiItemRendererAccess {
    @Accessor("itemsAtlas")
    void atomlib$setItemAtlas(GpuTexture texture);

    @Accessor("itemsProjectionMatrixBuffer")
    CachedOrthoProjectionMatrixBuffer atomlib$itemProjection();

    @Invoker("renderItemToAtlas")
    void atomlib$renderItemToAtlas(TrackingItemStackRenderState state, PoseStack pose, int x, int y, int size);
}
