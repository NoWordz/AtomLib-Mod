// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.mixin.client;

import com.atom.lib.NativePreparation;
import com.atom.lib.client.natives.NativePreparationScreen;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(TitleScreen.class)
abstract class TitleScreenMixin extends Screen {
    protected TitleScreenMixin(Component title) { super(title); }

    @Inject(method = "init", at = @At("TAIL"))
    private void atomlib$showNativePreparation(CallbackInfo callback) {
        if (NativePreparation.status().state() != NativePreparation.State.AVAILABLE) {
            addRenderableWidget(Button.builder(Component.translatable("atomlib.natives.title"), button ->
                    minecraft.setScreen(NativePreparationScreen.whenReady(this, () -> this)))
                    .bounds(8, 8, 140, 20).build());
        }
    }
}
