// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.mixin.client;

import com.mojang.renderpearl.api.textures.GpuTexture;
import net.minecraft.client.gui.render.GuiItemAtlas;
import net.minecraft.client.renderer.item.ItemStackRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

@Mixin(GuiItemAtlas.class)
public interface GuiItemAtlasAccess {
    @Accessor("texture")
    GpuTexture atomlib$colorTexture();

    @Accessor("depthTexture")
    GpuTexture atomlib$depthTexture();

    @Invoker("drawToSlot")
    void atomlib$drawToSlot(int x, int y, boolean clearSlot, ItemStackRenderState state);
}
