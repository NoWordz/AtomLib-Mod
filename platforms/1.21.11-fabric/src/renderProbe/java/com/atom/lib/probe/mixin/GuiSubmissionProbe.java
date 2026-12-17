package com.atom.lib.probe.mixin;

import com.atom.lib.probe.PresentedPixelProbe;
import com.atom.lib.probe.PresentedItemProbe;

import com.atom.lib.NativePreparation;
import com.atom.lib.client.render.MinecraftRenderBridge;
import com.atom.lib.probe.ReservedMarker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.render.state.GuiRenderState;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Shadow;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRenderer.class)
abstract class GuiSubmissionProbe {
    @Shadow @Final private GuiRenderState guiRenderState;

    @Inject(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/render/GuiRenderer;render(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V"))
    private void atomlib$submitItemReference(CallbackInfo callback) {
        Minecraft game = Minecraft.getInstance();
        if (game.screen == null || game.getOverlay() != null
                || NativePreparation.status().state() != NativePreparation.State.AVAILABLE) return;
        if (!PresentedPixelProbe.drawEnabled()) return;
        ReservedMarker.submit(layer -> layer.reserve(guiRenderState) != null);
        PresentedItemProbe.submitVanillaItems(game, new GuiGraphics(game, guiRenderState, 0, 0));
    }

    @Inject(method = "render", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/render/GuiRenderer;render(Lcom/mojang/blaze3d/buffers/GpuBufferSlice;)V",
            shift = At.Shift.AFTER))
    private void atomlib$drawAfterGuiSubmission(CallbackInfo callback) {
        Minecraft game = Minecraft.getInstance();
        if (game.screen == null || game.getOverlay() != null
                || NativePreparation.status().state() != NativePreparation.State.AVAILABLE) return;
        if (!PresentedPixelProbe.drawEnabled()) return;
        PresentedItemProbe.drawSkijaItems(game);
    }
}
