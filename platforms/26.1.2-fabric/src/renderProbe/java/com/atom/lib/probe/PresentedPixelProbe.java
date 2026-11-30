package com.atom.lib.probe;

import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;

public final class PresentedPixelProbe {
    private PresentedPixelProbe() {
    }

    public static final int EXPECTED = 0xff6afbbc;
    private static int frames;
    private static int originalWidth;
    private static int originalHeight;

    public static boolean drawEnabled() {
        return frames > 0;
    }

    public static void afterHostBlit(Minecraft minecraft) {
        if (minecraft.screen == null || minecraft.getOverlay() != null) return;
        var window = minecraft.getWindow();
        int width = window.getWidth();
        int height = window.getHeight();
        if (++frames > 600) throw new IllegalStateException("Timed out waiting for presented AtomLib pixels");

        int pixel = readBackbufferPixel(36, height - 1 - 36);
        if (frames == 1) {
            if (pixel == EXPECTED) throw new IllegalStateException("The unmodified frame already has the probe color");
            originalWidth = width;
            originalHeight = height;
            System.out.printf("AtomLib baseline backbuffer %dx%d ARGB=%08x%n", width, height, pixel);
            return;
        }
        if (pixel != EXPECTED) return;
        if (originalWidth > 0) {
            System.out.printf("AtomLib first presented frame %dx%d ARGB=%08x%n", width, height, pixel);
            GLFW.glfwSetWindowSize(window.handle(), width + 96, height + 64);
            originalWidth = -originalWidth;
            return;
        }
        if (width == -originalWidth && height == originalHeight) return;
        System.out.printf("PASS AtomLib presented frame after resize %dx%d ARGB=%08x%n", width, height, pixel);
        minecraft.stop();
    }

    private static int readBackbufferPixel(int x, int y) {
        int priorFramebuffer = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
        int priorBuffer = GL11.glGetInteger(GL11.GL_READ_BUFFER);
        try (MemoryStack stack = MemoryStack.stackPush()) {
            GL11.glReadBuffer(GL11.GL_BACK);
            var pixel = stack.malloc(4);
            GL11.glReadPixels(x, y, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            return 0xff000000 | (Byte.toUnsignedInt(pixel.get(0)) << 16)
                    | (Byte.toUnsignedInt(pixel.get(1)) << 8) | Byte.toUnsignedInt(pixel.get(2));
        } finally {
            GL11.glReadBuffer(priorBuffer);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, priorFramebuffer);
        }
    }
}
