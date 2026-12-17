package com.atom.lib.probe;

import com.atom.lib.NativePreparation;
import com.atom.lib.client.render.MinecraftRenderBridge;
import com.atom.lib.client.render.item.ItemIconRequest;
import com.atom.lib.geometry.Rect;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import org.lwjgl.system.MemoryStack;

/** Compares pixels presented by the vanilla GUI and the Skija item bridge in the same frame. */
public final class PresentedItemProbe {
    private static final int X = 12;
    private static final int Y = 76;
    private static final int ITEM_SIZE = 16;
    private static final int GAP = 24;
    private static final int BACKGROUND = 0xff242424;
    private static final int SECOND_COLUMN = X + 2 * GAP;
    private static long frameId;
    private static int captures;
    private static int captureWidth;
    private static int captureHeight;
    private static final double FROZEN_SPEED = 0.0;

    private PresentedItemProbe() {
    }

    /** One scope for vanilla GUI and the independent native atlas, including exceptional exits. */
    public static void renderPair(Minecraft game, GuiGraphicsExtractor graphics, Runnable vanilla) {
        var items = items();
        var option = game.options.glintSpeed();
        var extracted = game.gameRenderer.getGameRenderState().optionsRenderState;
        double previousOption = option.get();
        double previousExtracted = extracted.glintSpeed;
        try {
            // TextureTransform reads the extracted double, not the live option. Leave glint strength intact.
            option.set(FROZEN_SPEED);
            extracted.glintSpeed = FROZEN_SPEED;
            graphics.fill(X, Y, SECOND_COLUMN + ITEM_SIZE, Y + 4 * GAP, BACKGROUND);
            for (int i = 0; i < items.size(); i++) {
                graphics.item(items.get(i), X, Y + i * GAP);
            }
            vanilla.run();
            drawItems(game, items);
        } finally {
            try { option.set(previousOption); }
            finally { extracted.glintSpeed = previousExtracted; }
        }
    }

    private static void drawItems(Minecraft game, List<ItemStack> items) {
        int scale = game.getWindow().getGuiScale();
        List<ItemIconRequest> requests = new ArrayList<>();
        for (int i = 0; i < items.size(); i++) {
            requests.add(ItemIconRequest.fromNativeStack(Integer.toString(i), items.get(i), ITEM_SIZE * scale));
        }
        var bridge = MinecraftRenderBridge.get();
        try (var frame = bridge.itemIcons().prepare(requests, ++frameId)) {
            bridge.draw(canvas -> {
                for (int i = 0; i < items.size(); i++) {
                    frame.icon(Integer.toString(i)).paint(canvas, new Rect(SECOND_COLUMN * scale,
                            (Y + i * GAP) * scale, ITEM_SIZE * scale, ITEM_SIZE * scale), 1);
                }
            });
        }
    }

    static void verifyPresentation(int framebufferWidth, int framebufferHeight, int scale) {
        if (captures == 2 || (framebufferWidth == captureWidth && framebufferHeight == captureHeight)) return;
        captureWidth = framebufferWidth;
        captureHeight = framebufferHeight;
        int width = (SECOND_COLUMN + ITEM_SIZE - X) * scale;
        int height = 4 * GAP * scale;
        int top = Y * scale;
        var image = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        int priorFramebuffer = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, 0);
        int priorBuffer = GL11.glGetInteger(GL11.GL_READ_BUFFER);
        try (MemoryStack memory = MemoryStack.stackPush()) {
            GL11.glReadBuffer(GL11.GL_BACK);
            var pixels = memory.malloc(width * height * 4);
            GL11.glReadPixels(X * scale, framebufferHeight - top - height, width, height,
                    GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixels);
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int index = ((height - y - 1) * width + x) * 4;
                    int rgb = 0xff000000 | (Byte.toUnsignedInt(pixels.get(index)) << 16)
                            | (Byte.toUnsignedInt(pixels.get(index + 1)) << 8)
                            | Byte.toUnsignedInt(pixels.get(index + 2));
                    image.setRGB(x, y, rgb);
                }
            }
        } finally {
            GL11.glReadBuffer(priorBuffer);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, priorFramebuffer);
        }

        int capture = ++captures;
        try {
            ImageIO.write(image, "png", Path.of("atomlib-items-" + capture + ".png").toFile());
        } catch (IOException failure) {
            throw new IllegalStateException("Could not write the item probe capture", failure);
        }
        for (int row = 0; row < 4; row++) {
            int painted = 0;
            for (int y = row * GAP * scale; y < (row * GAP + ITEM_SIZE) * scale; y++) {
                for (int x = 0; x < ITEM_SIZE * scale; x++) {
                    int vanilla = image.getRGB(x, y);
                    int skija = image.getRGB(x + (SECOND_COLUMN - X) * scale, y);
                    if (vanilla != BACKGROUND) painted++;
                    if (vanilla != skija) {
                        throw new IllegalStateException("Presented item differs at row " + row + " pixel "
                                + x + "," + y + ": %08x vs %08x".formatted(vanilla, skija));
                    }
                }
            }
            if ((row == 3) != (painted == 0)) {
                throw new IllegalStateException("Unexpected visible item geometry at row " + row);
            }
        }
        System.out.printf("PASS AtomLib item pixels capture=%d %dx%d scale=%d (diamond, grass block, glint, empty)%n",
                capture, captureWidth, captureHeight, scale);
    }

    // RegistryDataCollector binds item components during connection. A title screen is too early,
    // and a running world normally has no Screen at all.
    public static boolean ready(Minecraft game) {
        return game.level != null && game.player != null && game.getOverlay() == null
                && NativePreparation.status().state() == NativePreparation.State.AVAILABLE
                && Items.DIAMOND.builtInRegistryHolder().areComponentsBound()
                && Items.GRASS_BLOCK.builtInRegistryHolder().areComponentsBound()
                && Items.DIAMOND_SWORD.builtInRegistryHolder().areComponentsBound();
    }

    static void requireCapture(int expected, int width, int height) {
        if (captures != expected || captureWidth != width || captureHeight != height) {
            throw new IllegalStateException("Missing four-row item comparison " + expected
                    + " at " + width + "x" + height + " (completed " + captures + ")");
        }
    }

    private static List<ItemStack> items() {
        var glint = new ItemStack(Items.DIAMOND_SWORD);
        glint.set(DataComponents.ENCHANTMENT_GLINT_OVERRIDE, true);
        return List.of(new ItemStack(Items.DIAMOND), new ItemStack(Items.GRASS_BLOCK), glint, ItemStack.EMPTY);
    }
}
