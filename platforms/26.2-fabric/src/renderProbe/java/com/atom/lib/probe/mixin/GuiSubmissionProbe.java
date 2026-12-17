package com.atom.lib.probe.mixin;

import com.atom.lib.probe.PresentedPixelProbe;
import com.atom.lib.probe.PresentedItemProbe;

import com.atom.lib.NativePreparation;
import com.atom.lib.client.render.MinecraftRenderBridge;
import com.atom.lib.probe.ReservedMarker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.render.GuiRenderer;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(GameRenderer.class)
abstract class GuiSubmissionProbe {
    @Redirect(method = "render(Lnet/minecraft/client/DeltaTracker;Z)V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/render/GuiRenderer;render()V"))
    private void atomlib$renderGui(GuiRenderer renderer) {
        Minecraft game = Minecraft.getInstance();
        var gui = game.gameRenderer.gameRenderState().guiRenderState;
        if (MinecraftRenderBridge.usesVulkan()) {
            if (game.gui.screen() != null && game.gui.overlay() == null
                    && NativePreparation.status().state() == NativePreparation.State.AVAILABLE) {
                ReservedMarker.submit(layer -> layer.reserve(gui) != null);
            }
            renderer.render();
            return;
        }
        if (!PresentedPixelProbe.beginGui(game)) {
            renderer.render();
            return;
        }
        ReservedMarker.submit(layer -> layer.reserve(gui) != null);
        PresentedItemProbe.renderPair(game, new GuiGraphicsExtractor(game, gui, 0, 0),
                renderer::render);
    }
}
