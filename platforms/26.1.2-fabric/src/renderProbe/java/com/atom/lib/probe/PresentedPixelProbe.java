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
    private static final String WORLD_HELP = "OpenGL item probe requires an isolated world. "
            + "Place it in build/render-probe-run/saves/<folder> for runRenderProbe, then enter it "
            + "or pass --quickPlaySingleplayer <folder> to the client.";
    private static final long STARTED = System.nanoTime();
    private static boolean waiting;
    private static int frames;
    private static int originalWidth;
    private static int originalHeight;

    private record Geometry(int width, int height, int scale) {}
    private static Geometry submitted, previous;
    private static boolean paired;
    private static String lastMismatch;

    /** Use the same geometry for extraction, both item columns and physical backbuffer sampling. */
    private static Geometry geometry(Minecraft game) {
        var window = game.getWindow();
        var view = game.gameRenderer.getGameRenderState().windowRenderState;
        var main = game.getMainRenderTarget();
        int width = window.getWidth(), height = window.getHeight(), scale = window.getGuiScale();
        if (width <= 0 || height <= 0 || scale <= 0 || view.isMinimized || view.isResized
                || view.width != width || view.height != height || view.guiScale != scale
                || window.getGuiScaledWidth() != Math.ceilDiv(width, scale)
                || window.getGuiScaledHeight() != Math.ceilDiv(height, scale)
                || main.width != width || main.height != height) return null;
        var color = main.getColorTexture();
        if (color == null || color.getWidth(0) != width || color.getHeight(0) != height) return null;
        return new Geometry(width, height, scale);
    }

    private static void reportMismatch(Minecraft game, Geometry gui, int[] viewport) {
        var window = game.getWindow();
        var view = game.gameRenderer.getGameRenderState().windowRenderState;
        var main = game.getMainRenderTarget();
        var color = main.getColorTexture();
        var detail = "submitted=" + gui + " window=" + window.getWidth() + "x" + window.getHeight()
                + " GUI=" + window.getGuiScaledWidth() + "x" + window.getGuiScaledHeight() + "@" + window.getGuiScale()
                + " extracted=" + view.width + "x" + view.height + "@" + view.guiScale
                + " target=" + main.width + "x" + main.height
                + " texture=" + (color == null ? "missing" : color.getWidth(0) + "x" + color.getHeight(0))
                + " viewport=" + java.util.Arrays.toString(viewport);
        if (!detail.equals(lastMismatch)) System.out.println("AtomLib waiting for aligned frame: " + detail);
        lastMismatch = detail;
    }

    public static boolean beginGui(Minecraft game) {
        submitted = PresentedItemProbe.ready(game) ? geometry(game) : null;
        paired = submitted != null && submitted.equals(previous) && originalWidth != 0
                && !(originalWidth < 0 && submitted.width() == -originalWidth && submitted.height() == originalHeight);
        return paired;
    }

    public static void afterHostBlit(Minecraft minecraft) {
        var gui = submitted;
        submitted = null;
        if (!PresentedItemProbe.ready(minecraft)) {
            previous = null;
            if (!waiting) {
                System.out.println(WORLD_HELP);
                waiting = true;
            }
            if (System.nanoTime() - STARTED >= 120_000_000_000L) {
                throw new IllegalStateException("Timed out after 120 s waiting for player, world, item components "
                        + "and native preparation. " + WORLD_HELP);
            }
            return;
        }
        if (++frames > 600) throw new IllegalStateException("Timed out waiting for presented AtomLib pixels");
        var frame = geometry(minecraft);
        int[] viewport = new int[4];
        GL11.glGetIntegerv(GL11.GL_VIEWPORT, viewport);
        if (frame == null || !frame.equals(gui) || viewport[0] != 0 || viewport[1] != 0
                || viewport[2] != frame.width() || viewport[3] != frame.height()) {
            reportMismatch(minecraft, gui, viewport);
            previous = null;
            return;
        }
        lastMismatch = null;
        // The first presentation at a new size establishes the geometry for the next complete GUI frame.
        // This decision uses dimensions only, before reading either item or marker pixels.
        if (!frame.equals(previous)) {
            previous = frame;
            System.out.printf("AtomLib aligned viewport, GUI and target %dx%d scale=%d%n",
                    frame.width(), frame.height(), frame.scale());
            return;
        }
        int width = frame.width(), height = frame.height();
        if (originalWidth != 0) {
            if (!paired) return;
            PresentedItemProbe.verifyPresentation(width, height, frame.scale());
        }

        int pixel = readBackbufferPixel(36, height - 1 - 36);
        if (originalWidth == 0) {
            if (pixel == EXPECTED) throw new IllegalStateException("The unmodified frame already has the probe color");
            originalWidth = width;
            originalHeight = height;
            System.out.printf("AtomLib baseline backbuffer %dx%d ARGB=%08x%n", width, height, pixel);
            return;
        }
        if (pixel != EXPECTED) return;
        if (originalWidth > 0) {
            PresentedItemProbe.requireCapture(1, width, height);
            System.out.printf("AtomLib first presented frame %dx%d ARGB=%08x%n", width, height, pixel);
            resizePending = true;
            originalWidth = -originalWidth;
            return;
        }
        if (width == -originalWidth && height == originalHeight) return;
        PresentedItemProbe.requireCapture(2, width, height);
        System.out.printf("PASS AtomLib presented frame after resize %dx%d ARGB=%08x%n", width, height, pixel);
        minecraft.stop();
    }

    private static boolean resizePending;

    // The 26.1.2 loop clears the resize flag before polling. A synchronous GLFW
    // resize at presentation would be lost before GameRenderer sees it.
    public static void beforePoll(Minecraft minecraft) {
        if (!resizePending) return;
        resizePending = false;
        GLFW.glfwSetWindowSize(minecraft.getWindow().handle(), -originalWidth + 96, originalHeight + 64);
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
