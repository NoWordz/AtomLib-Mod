// SPDX-License-Identifier: Apache-2.0
package com.atom.example.b.fabric;

import com.atom.lib.AtomLibRuntime;
import com.atom.lib.RuntimeHandle;
import com.atom.lib.client.render.MinecraftRenderBridge;
import com.atom.lib.client.render.PageRenderer;
import com.atom.lib.font.FontRegistry;
import com.atom.lib.geometry.Rect;
import com.atom.lib.geometry.Viewport;
import com.atom.lib.layout.*;
import io.github.humbleui.skija.Canvas;
import io.github.humbleui.skija.Font;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.PathBuilder;
import io.github.humbleui.types.RRect;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import java.util.List;

/** Two independent cached regions plus a host-owned route overlay. */
final class TrailScreen extends Screen {
    private static final NodeId MAP = new NodeId("trail.map");
    private static final NodeId SWITCH = new NodeId("trail.switch");
    private static final LayoutTree TREE = new LayoutTree(new LayoutNode(new NodeId("trail"),
            LayoutStyle.column().align(LayoutStyle.Align.CENTER).justify(LayoutStyle.Justify.CENTER)
                    .spacing(8, 12), List.of(regionNode(MAP, 144), regionNode(SWITCH, 48)), null, 0));
    private static LayoutNode regionNode(NodeId id, int height) {
        var style = LayoutStyle.row().size(Length.percent(100), Length.points(height))
                .limits(0, 0, 304, height);
        return new LayoutNode(id, style, List.of(), null, 0);
    }

    private record SwitchInk(String label, boolean enabled) {}
    private final RuntimeHandle resources;
    private final PageRenderer page;
    private final PageRenderer.Region<String> map;
    private final PageRenderer.Region<SwitchInk> toggle;
    private final Font heading, label;
    private PresentationFrame displayed;
    private boolean showRoute;

    TrailScreen(long budget) {
        super(Text.translatable("atomlib_example_b.trail.title"));
        resources = AtomLibRuntime.open("atomlib_example_b");
        try {
            var host = MinecraftRenderBridge.openHost("atomlib_example_b", budget);
            resources.own(host);
            var fonts = new FontRegistry(resources);
            fonts.registerDefaults();
            heading = fonts.openFont(FontRegistry.DEFAULT_BOLD, 19, "A");
            resources.own(heading);
            label = fonts.openFont(FontRegistry.DEFAULT_REGULAR, 14, "A");
            resources.own(label);
            page = host.createPageRenderer("trail");
            resources.own(page);
            map = page.region(MAP, this::paintMap);
            toggle = page.region(SWITCH, this::paintSwitch);
        } catch (RuntimeException | Error failure) {
            try (var cleanup = resources) { throw failure; }
        }
    }

    @Override public void render(DrawContext graphics, int x, int y, float delta) {
        var window = client.getWindow();
        if (window.getFramebufferWidth() <= 0 || window.getFramebufferHeight() <= 0) {
            displayed = null;
            return;
        }
        var viewport = new Viewport(width, height, (float)window.getScaleFactor());
        var ink = new SwitchInk(Text.translatable("atomlib_example_b.trail.route").getString(), showRoute);
        graphics.draw();
        var next = page.prepare(TREE, viewport, plan -> {
            plan.draw((c, f) -> c.drawColor(0xff101e25));
            plan.region(map, title.getString());
            if (ink.enabled()) plan.draw((c, f) -> paintRoute(c, f.box(MAP).border()));
            plan.region(toggle, ink);
        });
        page.drawMain();
        displayed = next;
    }

    @Override public boolean mouseClicked(double x, double y, int button) {
        if (button == 0 && displayed != null) {
            var row = displayed.box(SWITCH);
            if (row.hit().intersect(row.clip()).contains((float)x, (float)y)) {
                showRoute = !showRoute;
                return true;
            }
        }
        return super.mouseClicked(x, y, button);
    }

    private void paintMap(Canvas c, Rect box, String name) {
        var bounds = RRect.makeXYWH(0, 0, box.width(), box.height(), 14);
        try (var p = new Paint().setAntiAlias(true); var mountains = new PathBuilder()) {
            c.clipRRect(bounds, true);
            c.drawColor(0xffffbd83);
            c.scale(box.width()/304, box.height()/144);
            c.drawCircle(244, 44, 24, p.setColor(0xffffefbd));
            for (int i = 0; i < 3; i++) {
                float h = 48 + 26*i;
                mountains.moveTo(0,h).cubicTo(90,h+54,126,h-48,189,h+4)
                        .cubicTo(233,h+40,260,h-21,304,h).lineTo(304,144).lineTo(0,144).closePath();
                try (var ridge = mountains.detach()) {
                    c.drawPath(ridge, p.setColor(i==0 ? 0xffde805d : i==1 ? 0xff94565a : 0xff304753));
                }
            }
            c.drawString(name, 17, 32, heading, p.setColor(0xff352d39));
        }
    }

    private void paintSwitch(Canvas c, Rect box, SwitchInk input) {
        try (var p = new Paint().setAntiAlias(true)) {
            float y = box.height()/2, x = box.right()-56;
            c.drawRRect(RRect.makeXYWH(0,0,box.width(),box.height(),12),p.setColor(0xff21343e));
            c.drawString(input.label(),16,y+5,label,p.setColor(0xfff5f5e7));
            c.drawRRect(RRect.makeXYWH(x,y-11,40,22,11),p.setColor(input.enabled()?0xffffbd83:0xff516773));
            c.drawCircle(x+(input.enabled()?29:11),y,8,p.setColor(input.enabled()?0xff21343e:0xfff5f5e7));
        }
    }

    private static void paintRoute(Canvas c, Rect box) {
        try (var p = new Paint().setAntiAlias(true)) {
            c.translate(box.x(),box.y());
            c.scale(box.width()/304, box.height()/144);
            p.setColor(0xffffedb4).setStrokeWidth(2);
            c.drawPolygon(new float[]{32,122,68,106,99,111,151,83,179,88,214,66},p);
            c.drawCircle(32,122,4,p);
            c.drawCircle(214,66,5,p);
        }
    }

    @Override public void removed() {
        displayed = null;
        try (resources) { super.removed(); }
    }
}
