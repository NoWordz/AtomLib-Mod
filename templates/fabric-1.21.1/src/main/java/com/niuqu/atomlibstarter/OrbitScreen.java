package com.niuqu.atomlibstarter;

import com.atom.lib.AtomLibRuntime;
import com.atom.lib.RuntimeHandle;
import com.atom.lib.client.render.MinecraftRenderBridge;
import com.atom.lib.client.render.PageRenderer;
import com.atom.lib.font.FontRegistry;
import com.atom.lib.geometry.Viewport;
import com.atom.lib.layout.LayoutNode;
import com.atom.lib.layout.LayoutStyle;
import com.atom.lib.layout.LayoutTree;
import com.atom.lib.layout.Length;
import com.atom.lib.layout.NodeId;
import com.atom.lib.layout.PresentationFrame;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.text.Text;
import org.lwjgl.glfw.GLFW;

final class OrbitScreen extends Screen {
    private static final NodeId SKY = new NodeId("sky"), CONTROLS = new NodeId("controls");
    private static final LayoutTree TREE = new LayoutTree(new LayoutNode(new NodeId("orbit"),
            LayoutStyle.column().align(LayoutStyle.Align.CENTER).justify(LayoutStyle.Justify.CENTER)
                    .spacing(8, 8), java.util.List.of(panel(SKY, 162), panel(CONTROLS, 42)), null, 0));

    private static LayoutNode panel(NodeId id, int height) {
        var style = LayoutStyle.row().size(Length.percent(100), Length.points(height))
                .limits(0, 0, 364, height);
        return LayoutNode.leaf(id.value(), style, null, 0);
    }

    private final RuntimeHandle resources;
    private final PageRenderer page;
    private final PageRenderer.Region<OrbitArt.Sky> sky;
    private final PageRenderer.Region<OrbitArt.Controls> controls;
    private final OrbitClock clock = new OrbitClock();
    private PresentationFrame displayed;
    private boolean spaceHeld;

    OrbitScreen() {
        super(Text.translatable("atomlibstarter.title"));
        resources = AtomLibRuntime.open(StarterClient.ID);
        try {
            var host = MinecraftRenderBridge.openHost(StarterClient.ID, 16L << 20);
            resources.own(host);
            var fonts = new FontRegistry(resources);
            fonts.registerDefaults();
            var heading = fonts.openFont(FontRegistry.DEFAULT_BOLD, 19, "A");
            resources.own(heading);
            var label = fonts.openFont(FontRegistry.DEFAULT_REGULAR, 13, "A");
            resources.own(label);
            var art = new OrbitArt(heading, label);
            page = host.createPageRenderer("orbit");
            resources.own(page);
            sky = page.region(SKY, art::sky);
            controls = page.region(CONTROLS, art::controls);
        } catch (RuntimeException | Error failure) {
            try (resources) { throw failure; }
        }
    }

    private static String text(String key) { return Text.translatable("atomlibstarter." + key).getString(); }

    @Override public void render(DrawContext graphics, int mouseX, int mouseY, float delta) {
        var window = client.getWindow();
        if (resources.isClosed() || window.getFramebufferWidth() <= 0 || window.getFramebufferHeight() <= 0) {
            displayed = null;
            return;
        }
        var viewport = new Viewport(width, height, (float) window.getScaleFactor());
        var scene = new OrbitArt.Sky(title.getString(), text("satellite"), text("close"));
        var button = new OrbitArt.Controls(clock.paused(), text(clock.paused() ? "resume" : "pause"), text("space"));
        double angle = clock.angle(System.nanoTime());

        graphics.draw(); // Complete Minecraft batches before borrowing the shared bridge.
        var next = page.prepare(TREE, viewport, plan -> {
            plan.draw((c, frame) -> c.drawColor(0xff080f20));
            plan.region(sky, scene);
            // Only the overlay needs time. Do not add angle or frame number to a region key.
            plan.draw((c, frame) -> OrbitArt.satellite(c, frame.box(SKY).border(), angle));
            plan.region(controls, button);
        });
        page.drawMain();
        displayed = next;
    }

    @Override public boolean keyPressed(int key, int scanCode, int modifiers) {
        if (key != GLFW.GLFW_KEY_SPACE) return super.keyPressed(key, scanCode, modifiers);
        if (!spaceHeld) clock.toggle();
        spaceHeld = true;
        return true;
    }

    @Override public boolean keyReleased(int key, int scanCode, int modifiers) {
        if (key != GLFW.GLFW_KEY_SPACE) return super.keyReleased(key, scanCode, modifiers);
        spaceHeld = false;
        return true;
    }

    @Override public boolean mouseClicked(double x, double y, int button) {
        if (button == 0 && displayed != null) {
            var row = displayed.box(CONTROLS);
            if (row.hit().intersect(row.clip()).contains((float)x, (float)y)) {
                clock.toggle();
                return true;
            }
        }
        return super.mouseClicked(x, y, button);
    }

    void release() {
        displayed = null;
        resources.close(); // Reverse ownership order. Never close the platform bridge.
    }

    @Override public void removed() {
        try { release(); } finally { super.removed(); }
    }
}
