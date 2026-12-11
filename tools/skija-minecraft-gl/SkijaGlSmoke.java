// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import io.github.humbleui.skija.BackendRenderTarget;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.ColorType;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.skija.SurfaceOrigin;
import org.lwjgl.opengl.GL;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicInteger;

import static org.lwjgl.glfw.GLFW.*;
import static org.lwjgl.opengl.GL33C.*;

/** Runs on the real driver of each native build host without starting Minecraft. */
public final class SkijaGlSmoke {
    public static void main(String[] args) {
        if (!glfwInit()) throw new IllegalStateException("Cannot initialize GLFW");
        try {
            glfwWindowHint(GLFW_VISIBLE, GLFW_FALSE);
            glfwWindowHint(GLFW_CONTEXT_VERSION_MAJOR, 3);
            glfwWindowHint(GLFW_CONTEXT_VERSION_MINOR, 3);
            glfwWindowHint(GLFW_OPENGL_PROFILE, GLFW_OPENGL_CORE_PROFILE);
            glfwWindowHint(GLFW_OPENGL_FORWARD_COMPAT, GLFW_TRUE);
            long window = glfwCreateWindow(16, 16, "AtomLib GL", 0, 0);
            if (window == 0) throw new IllegalStateException("Cannot create an OpenGL core context");
            try {
                glfwMakeContextCurrent(window);
                GL.createCapabilities();
                System.out.printf("%s / %s / %s%n", glGetString(GL_VENDOR), glGetString(GL_RENDERER), glGetString(GL_VERSION));
                draw(false);
                draw(true);
            } finally {
                GL.setCapabilities(null);
                glfwDestroyWindow(window);
            }
        } finally {
            glfwTerminate();
        }
    }

    private static void draw(boolean countResolver) {
        int texture = glGenTextures();
        int fbo = glGenFramebuffers();
        try {
            glBindTexture(GL_TEXTURE_2D, texture);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, 16, 16, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
            glBindFramebuffer(GL_FRAMEBUFFER, fbo);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
            if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) throw new IllegalStateException("Incomplete FBO");

            var calls = new AtomicInteger();
            var provider = GL.getFunctionProvider();
            try (var context = SkijaGlEntrypoints.makeContext(GL.getCapabilities(),
                        countResolver ? name -> {
                            if (!name.startsWith("gl")) throw new IllegalArgumentException(name);
                            calls.incrementAndGet();
                            return provider.getFunctionAddress(name);
                        } : null);
                 var target = BackendRenderTarget.makeGL(16, 16, 0, 0, fbo, GL_RGBA8);
                 var surface = Surface.wrapBackendRenderTarget(context, target, SurfaceOrigin.BOTTOM_LEFT, ColorType.RGBA_8888, null);
                 var pixels = new Bitmap()) {
                surface.getCanvas().clear(0xff2468ac);
                if (!pixels.allocN32Pixels(16, 16) || !surface.readPixels(pixels, 0, 0)) {
                    throw new IllegalStateException("Readback failed");
                }
                for (int y = 0; y < 16; y++) for (int x = 0; x < 16; x++) {
                    if (pixels.getColor(x, y) != 0xff2468ac) throw new IllegalStateException("Wrong output pixel");
                }
                if (countResolver && calls.get() == 0) throw new IllegalStateException("LWJGL resolver was not used");
                if (glGetError() != GL_NO_ERROR) throw new IllegalStateException("Invalid GL operation");
                System.out.printf("PASS Windows/macOS/Linux host GL, 256 pixels, counted lookups=%d%n", calls.get());
            }
        } finally {
            glDeleteFramebuffers(fbo);
            glDeleteTextures(texture);
        }
    }
}
