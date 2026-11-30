package com.atom.lib.platform.fabric;

import com.atom.lib.client.render.GlContext;
import com.atom.lib.layout.internal.YogaNatives;
import com.atom.lib.natives.ClientNatives;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import org.lwjgl.sdl.SDLVideo;

public final class AtomLibClient implements ClientModInitializer {
    @Override public void onInitializeClient() {
        GlContext.setProvider(SDLVideo::SDL_GL_GetCurrentContext);
        ClientNatives.start(FabricLoader.getInstance().getGameDir(), YogaNatives::hasConfiguredNative,
                YogaNatives::usePreparedNative, YogaNatives::initializePreparedNative);
    }
}
