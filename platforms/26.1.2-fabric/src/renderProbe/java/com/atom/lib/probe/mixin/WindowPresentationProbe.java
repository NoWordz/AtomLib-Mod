package com.atom.lib.probe.mixin;

import com.atom.lib.probe.PresentedPixelProbe;
import com.atom.lib.probe.PresentedItemProbe;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class WindowPresentationProbe {
    @Inject(method = "runTick", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/systems/RenderSystem;flipFrame(Lcom/mojang/blaze3d/TracyFrameCapture;)V"))
    private void atomlib$checkPresentedPixel(CallbackInfo callback) {
        Minecraft game = (Minecraft) (Object) this;
        PresentedItemProbe.verifyPresentation(game);
        PresentedPixelProbe.afterHostBlit(game);
    }
}
