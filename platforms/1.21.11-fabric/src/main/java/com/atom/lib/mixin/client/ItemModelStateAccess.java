// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.mixin.client;

import net.minecraft.client.renderer.item.ItemStackRenderState;
import net.minecraft.client.renderer.special.SpecialModelRenderer;
import net.minecraft.client.renderer.rendertype.RenderType;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(ItemStackRenderState.class)
public interface ItemModelStateAccess {
    @Accessor("activeLayerCount")
    int atomlib$activeLayerCount();

    @Accessor("layers")
    ItemStackRenderState.LayerRenderState[] atomlib$layers();

    @Mixin(ItemStackRenderState.LayerRenderState.class)
    interface Layer {
        @Accessor("specialRenderer")
        SpecialModelRenderer<?> atomlib$specialRenderer();

        @Accessor("renderType")
        RenderType atomlib$renderType();

        @Accessor("foilType")
        ItemStackRenderState.FoilType atomlib$foilType();
    }
}
