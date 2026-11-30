// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.mixin.client;

import com.atom.lib.client.render.MinecraftRenderBridge;
import com.mojang.blaze3d.textures.GpuTexture;
import net.minecraft.client.gui.render.GuiItemAtlas;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(GuiItemAtlas.class)
abstract class VulkanItemAtlasTextureMixin {
    @ModifyArg(method = "<init>", index = 1, at = @At(value = "INVOKE", ordinal = 0,
            target = "Lcom/mojang/blaze3d/systems/GpuDevice;createTexture(Ljava/lang/String;ILcom/mojang/blaze3d/GpuFormat;IIII)Lcom/mojang/blaze3d/textures/GpuTexture;"))
    private int atomlib$allowGpuCopy(int usage) {
        return MinecraftRenderBridge.usesVulkan() ? usage | GpuTexture.USAGE_COPY_SRC : usage;
    }
}
