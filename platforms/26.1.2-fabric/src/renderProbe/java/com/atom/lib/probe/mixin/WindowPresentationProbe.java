package com.atom.lib.probe.mixin;

import com.atom.lib.probe.PresentedPixelProbe;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = Minecraft.class, priority = 1100)
abstract class WindowPresentationProbe {
    @Inject(method = "close", at = @At("HEAD"))
    private void atomlib$releaseMarker(CallbackInfo callback) {
        com.atom.lib.probe.ReservedMarker.close();
    }

    @Inject(method = "run()V", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/systems/RenderSystem;pollEvents()V"))
    private void atomlib$resizeBeforePoll(CallbackInfo callback) {
        PresentedPixelProbe.beforePoll((Minecraft) (Object) this);
    }

    @Inject(method = "renderFrame(Z)V", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/systems/RenderSystem;flipFrame(Lcom/mojang/blaze3d/TracyFrameCapture;)V"))
    private void atomlib$checkPresentedPixel(CallbackInfo callback) {
        Minecraft game = (Minecraft) (Object) this;
        PresentedPixelProbe.afterHostBlit(game);
    }
}
