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

    @Inject(method = "renderFrame", at = @At(value = "INVOKE",
            target = "Lcom/mojang/renderpearl/api/device/GpuSurface;present()V"))
    private void atomlib$checkPresentedPixel(CallbackInfo callback) {
        Minecraft game = (Minecraft) (Object) this;
        if (com.atom.lib.client.render.MinecraftRenderBridge.usesVulkan()) {
            // GL backbuffer readback is not a Vulkan presentation check.
            if (com.atom.lib.probe.ReservedMarker.consumed()) {
                System.out.println("AtomLib Vulkan GUI marker reused and submitted; presented pixels not measured");
                game.stop();
            }
            return;
        }
        PresentedPixelProbe.afterHostBlit(game);
    }
}
