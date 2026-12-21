// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.AtomLibRuntime;
import org.junit.jupiter.api.Test;
import org.lwjgl.opengl.GL;
import org.lwjgl.sdl.SDLVideo;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.sdl.SDLInit.*;
import static org.lwjgl.sdl.SDLVideo.*;
import static org.lwjgl.sdl.SDLError.SDL_GetError;

final class SdlFrameTest {
    @Test void firstFrameAndTargetReplacement() {
        assertTrue(SDL_Init(SDL_INIT_VIDEO), () -> SDL_GetError());
        long window = 0, context = 0;
        var fixture = new HiddenGlFixture() {};
        try {
            assertTrue(SDL_GL_SetAttribute(SDL_GL_CONTEXT_MAJOR_VERSION, 3));
            assertTrue(SDL_GL_SetAttribute(SDL_GL_CONTEXT_MINOR_VERSION, 3));
            assertTrue(SDL_GL_SetAttribute(SDL_GL_CONTEXT_PROFILE_MASK, SDL_GL_CONTEXT_PROFILE_CORE));
            window = SDL_CreateWindow("AtomLib SDL", 64, 64, SDL_WINDOW_OPENGL | SDL_WINDOW_HIDDEN);
            assertNotEquals(0, window, () -> SDL_GetError());
            context = SDL_GL_CreateContext(window);
            assertNotEquals(0, context, () -> SDL_GetError());
            GlContext.setProvider(SDLVideo::SDL_GL_GetCurrentContext);
            GL.createCapabilities();
            try (var runtime = AtomLibRuntime.open("sdl-test");
                 var bridge = new SkijaRenderBridge(runtime, SDLVideo::SDL_GL_GetProcAddress)) {
                for (int size : new int[]{16, 16, 32}) {
                    var target = fixture.framebuffer(size, size);
                    bridge.draw(target, canvas -> canvas.clear(0xff123456));
                    assertArrayEquals(new int[]{18, 52, 86, 255}, fixture.pixel(target, size-1, size-1));
                }
            }
        } finally {
            fixture.disposers.forEach(Runnable::run);
            GL.setCapabilities(null);
            GlContext.setProvider(org.lwjgl.glfw.GLFW::glfwGetCurrentContext);
            if (context != 0) SDL_GL_DestroyContext(context);
            if (window != 0) SDL_DestroyWindow(window);
            SDL_Quit();
        }
    }
}
