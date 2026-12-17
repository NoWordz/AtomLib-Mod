package com.niuqu.atomlibstarter;

import com.atom.lib.NativePreparation;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.option.KeyBinding;
import net.minecraft.client.util.InputUtil;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

public final class StarterClient implements ClientModInitializer {
    static final String ID = "atomlibstarter";

    @Override public void onInitializeClient() {
        var open = KeyBindingHelper.registerKeyBinding(new KeyBinding("key.atomlibstarter.open",
                InputUtil.Type.KEYSYM, GLFW.GLFW_KEY_O, "key.categories.atomlibstarter"));
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            while (open.wasPressed()) {
                if (client.player == null || client.currentScreen != null) continue;
                var status = NativePreparation.status();
                switch (status.state()) {
                    case AVAILABLE -> client.setScreen(screen());
                    case FAILED -> client.player.sendMessage(Text.translatable("atomlibstarter.unavailable",
                            status.detail()), false);
                    default -> client.player.sendMessage(Text.translatable("atomlibstarter.preparing"), true);
                }
            }
        });
        ClientLifecycleEvents.CLIENT_STOPPING.register(client -> {
            if (client.currentScreen instanceof OrbitScreen screen) screen.release();
        });
    }

    /** Call on the client render thread. Each opening gets a fresh owner and clock. */
    public static Screen screen() {
        var status = NativePreparation.status();
        if (status.state() != NativePreparation.State.AVAILABLE)
            throw new IllegalStateException("AtomLib " + status.state() + " " + status.detail(), status.failure());
        return new OrbitScreen();
    }
}
