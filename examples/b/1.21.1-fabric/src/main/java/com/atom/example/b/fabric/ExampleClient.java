// SPDX-License-Identifier: Apache-2.0
package com.atom.example.b.fabric;

import com.atom.example.b.ExamplePainter;
import com.atom.example.b.ExamplePages;
import com.atom.lib.AtomLibRuntime;
import com.atom.lib.NativePreparation;
import com.atom.lib.RuntimeHandle;
import com.atom.lib.client.render.*;
import com.atom.lib.font.FontRegistry;
import com.atom.lib.geometry.Rect;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Font;
import net.fabricmc.api.ClientModInitializer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;

public final class ExampleClient implements ClientModInitializer {
    @Override public void onInitializeClient() { }

    /** Call client.setScreen(ExampleClient.screen(8L << 20)). A zero budget exercises the direct fallback. */
    public static Screen screen(long budget) {
        if (NativePreparation.status().state() != NativePreparation.State.AVAILABLE)
            throw new IllegalStateException(NativePreparation.status().detail());
        return new PageScreen(budget);
    }

    /** Standard page with automatic regional caching. Pass zero to exercise uncached painting. */
    public static Screen pipelineScreen(long budget) {
        if (NativePreparation.status().state() != NativePreparation.State.AVAILABLE)
            throw new IllegalStateException(NativePreparation.status().detail());
        return new TrailScreen(budget);
    }

    private static final class PageScreen extends Screen {
        private final RuntimeHandle resources;
        private final RenderHost host;
        private final Font font;
        private GpuLayer panel;
        private int scale;
        private long revision;

        PageScreen(long budget) {
            super(Text.literal("AtomLib Yoga"));
            resources = AtomLibRuntime.open("atomlib_example_b");
            try {
                host = MinecraftRenderBridge.openHost("atomlib_example_b",budget);
                resources.own(host);
                var fonts = new FontRegistry(resources);
                fonts.registerDefaults();
                font = fonts.openFont(FontRegistry.DEFAULT_REGULAR,14,"A");
                resources.own(font);
            } catch (RuntimeException | Error failure) {
                try (var cleanup = resources) { throw failure; }
            }
        }

        private void paintPanel(Canvas canvas) {
            canvas.scale(scale,scale);
            ExamplePainter.paint(canvas,font);
        }

        @Override public void render(DrawContext graphics, int mouseX, int mouseY, float delta) {
            var target = client.getFramebuffer();
            if (target.textureWidth <= 0 || target.textureHeight <= 0) return;
            int density = (int)client.getWindow().getScaleFactor();
            int w = (int)ExamplePages.DEFAULT_WIDTH * density, h = (int)ExamplePages.DEFAULT_HEIGHT * density;
            if (scale != density) {
                if (panel != null) panel.close();
                panel = host.createLayer("page",w,h);
                scale = density;
                revision++;
            }
            int x = (target.textureWidth-w)/2, y = (target.textureHeight-h)/2;
            graphics.draw();
            // Position alone never changes this page's pixels. The host increments revision for raster changes.
            var update = panel.update(revision,this::paintPanel);
            if (update.status() != LayerUpdate.Status.UNAVAILABLE) {
                var destination = new FramebufferTarget(target,target.fbo,target.getColorAttachment(),
                        target.textureWidth,target.textureHeight);
                var result = panel.compositeGl(destination,new Rect(x,y,w,h),1);
                if (result.status() == LayerPresentation.Status.DRAWN) return;
            }
            host.drawMain((canvas,frame) -> {
                if (panel.isReady(revision)) panel.drawInto(frame,x,y,1);
                else { canvas.translate(x,y); paintPanel(canvas); }
            });
        }

        @Override public void removed() {
            try (resources; var page = panel) { super.removed(); }
        }
    }
}
