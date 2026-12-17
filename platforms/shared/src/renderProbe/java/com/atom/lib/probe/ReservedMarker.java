// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.probe;

import com.atom.lib.client.render.*;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.types.Rect;
import java.util.function.Predicate;

/** Shared by the four modern probe mods. The marker must come through vanilla GUI submission. */
public final class ReservedMarker {
    private static RenderHost host;
    private static GuiTextureLayer gui;
    private static GpuLayer ink;
    private static boolean submitted;
    private static int reused;

    private ReservedMarker() {}

    public static void submit(Predicate<GuiTextureLayer> reserve) {
        if (host == null) {
            host = MinecraftRenderBridge.openHost("atomlib_render_probe", 48 * 48 * 4);
            gui = new GuiTextureLayer("AtomLib marker");
            ink = host.createLayer("marker", 48, 48);
        }
        if (!host.capabilities().guiLayer() || !reserve.test(gui)) return;
        var update = ink.update(1, canvas -> canvas.clear(PresentedPixelProbe.EXPECTED));
        gui.draw((canvas, frame) -> {
            canvas.clear(0);
            if (!ink.isReady(1)) {
                try (var paint = new Paint().setColor(PresentedPixelProbe.EXPECTED)) {
                    canvas.drawRect(Rect.makeXYWH(20,20,48,48),paint);
                }
            } else ink.drawInto(frame,20,20,1);
        });
        if (update.status() == LayerUpdate.Status.UNAVAILABLE)
            throw new IllegalStateException("Probe fell back to direct drawing: " + update.reason());
        if (update.status() == LayerUpdate.Status.REUSED) reused++;
        submitted = true;
    }

    public static boolean consumed() {
        if (!submitted) return false;
        submitted = false;
        return reused > 0;
    }

    public static void close() {
        // Called before platform shutdown and after GuiRenderer has consumed its last reservation.
        try (var lease = host; var panel = ink; var layer = gui) {
            gui = null;
            ink = null;
            host = null;
        }
    }
}
