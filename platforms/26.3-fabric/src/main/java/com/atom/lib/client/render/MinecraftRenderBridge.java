// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.AtomLibRuntime;
import com.atom.lib.RuntimeHandle;
import com.atom.lib.render.CustomPainter;
import com.atom.lib.geometry.Rect;
import com.atom.lib.client.render.backdrop.*;
import com.atom.lib.client.render.item.MinecraftItemIcons;
import com.mojang.renderpearl.backend.opengl.GlTexture;
import org.lwjgl.sdl.SDLVideo;
import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.ColorAlphaType;
import java.util.function.Function;
import net.minecraft.client.Minecraft;

/** Client-only explicit access; Fabric client entrypoint does not initialize it. */
public final class MinecraftRenderBridge implements AutoCloseable {
    private static MinecraftRenderBridge instance;
    private final RuntimeHandle runtime=AtomLibRuntime.open("atomlib-minecraft-render");
    private final SkijaRenderBridge bridge=new SkijaRenderBridge(runtime, SDLVideo::SDL_GL_GetProcAddress);
    private VulkanGuiBackend vulkan;
    public static void invalidateIfOpen(){RenderSystem.assertOnRenderThread();if(instance!=null)instance.invalidate();}
    private MinecraftItemIcons itemIcons;
    private BackdropRenderer backdrop;
    // Per-screen counters can restart or interleave. Every convenience capture gets a device-local sequence.
    private long backdropSequence;

    public static boolean usesVulkan() {
        var device = RenderSystem.tryGetDevice();
        return device != null && "Vulkan".equalsIgnoreCase(device.getDeviceInfo().backendName());
    }

    VulkanGuiBackend vulkan() {
        RenderSystem.assertOnRenderThread();
        if (vulkan == null) vulkan = new VulkanGuiBackend(RenderSystem.getDevice());
        return vulkan;
    }

    public MinecraftItemIcons itemIcons() {
        RenderSystem.assertOnRenderThread();
        SkijaRenderBridge.assertOutsideSkijaPass();
        if (itemIcons == null) itemIcons = new MinecraftItemIcons(bridge);
        return itemIcons;
    }
    private BackdropRenderer backdrop(){SkijaRenderBridge.assertOutsideSkijaPass();if(backdrop==null)backdrop=new BackdropRenderer();return backdrop;}
    /** GUI-unit convenience; flush host batches before calling. Padding and physical rounding belong to Lib. */
    public BackdropOutcome drawBackdrop(Rect bounds,float pixelsPerUnit,BackdropStyle style,long frameId){
        return drawBackdrop(bounds,pixelsPerUnit,style,frameId,1);
    }
    public BackdropOutcome drawBackdrop(Rect bounds,float pixelsPerUnit,BackdropStyle style,long frameId,float maxLuminance){
        RenderSystem.assertOnRenderThread();if(!Float.isFinite(pixelsPerUnit)||pixelsPerUnit<=0)throw new IllegalArgumentException("Invalid pixel density");
        float x=(float)Math.floor(bounds.x()*pixelsPerUnit),y=(float)Math.floor(bounds.y()*pixelsPerUnit);
        var physical=new Rect(x,y,(float)Math.ceil(bounds.right()*pixelsPerUnit)-x,(float)Math.ceil(bounds.bottom()*pixelsPerUnit)-y);
        var scaled=new BackdropStyle(style.blurRadius()*pixelsPerUnit,style.cornerRadius()*pixelsPerUnit,style.opacity(),style.fallbackColor());
        var target=target();return backdrop().render(target,target,physical,scaled,++backdropSequence,maxLuminance);
    }
    /** Explicit source and destination supports a host's own HUD/cache stage. */
    public BackdropOutcome drawBackdrop(FramebufferTarget source,FramebufferTarget destination,Rect physicalBounds,BackdropStyle style,long frameId){RenderSystem.assertOnRenderThread();return backdrop().render(source,destination,physicalBounds,style,++backdropSequence);}
    public BackdropOutcome drawBackdrop(FramebufferTarget source,FramebufferTarget destination,Rect physicalBounds,BackdropStyle style,long frameId,float maxLuminance){RenderSystem.assertOnRenderThread();return backdrop().render(source,destination,physicalBounds,style,++backdropSequence,maxLuminance);}
    private MinecraftRenderBridge() { }

    /** Share the platform device. Close only the returned lease when the screen or client feature ends. */
    public static RenderHost openHost(String modId, long maxLayerBytes) {
        var owner = get();
        com.atom.lib.client.render.item.MinecraftItemIcons.ensureReloadHook();
        return owner.bridge.openHost(modId, maxLayerBytes, MinecraftRenderBridge::capabilities, null, owner::vulkan);
    }

    private static RenderCapabilities capabilities() {
        var device = RenderSystem.tryGetDevice();
        if (device == null) return RenderCapabilities.NONE;
        if (usesVulkan()) return RenderCapabilities.GUI_VULKAN;
        if (!(((com.atom.lib.mixin.client.GlRenderBackendAccess.Device) device).atomlib$backend() instanceof com.atom.lib.mixin.client.GlRenderBackendAccess.GlDevice)) return RenderCapabilities.NONE;
        return GlContext.current() == 0 ? RenderCapabilities.NONE : RenderCapabilities.GUI_GL;
    }

    public static MinecraftRenderBridge get() {
        RenderSystem.assertOnRenderThread();
        if(instance==null) instance=new MinecraftRenderBridge();
        return instance;
    }
    /** Physical framebuffer coordinates; caller flushes pending DrawContext first. */
    public void draw(CustomPainter painter) {
        RenderSystem.assertOnRenderThread();
        RenderTarget target=Minecraft.getInstance().gameRenderer.mainRenderTarget();
        if(target.width<=0 || target.height<=0) return;
        bridge.draw(target(), painter);
    }
    public void drawFrame(BorrowedFramePainter painter) { RenderSystem.assertOnRenderThread();bridge.drawFrame(target(),painter); }
    public void recordFrame(BorrowedFramePainter painter) {
        RenderSystem.assertOnRenderThread();
        if (usesVulkan()) {
            var target = Minecraft.getInstance().gameRenderer.mainRenderTarget();
            vulkan().record(target.width, target.height, painter);
            return;
        }
        bridge.recordFrame(target(), painter);
    }

    void drawFrame(RenderTarget target, BorrowedFramePainter painter) {
        RenderSystem.assertOnRenderThread();
        bridge.drawFrame(framebuffer(target), painter);
    }
    static void releaseTargetIfOpen(RenderTarget target) {
        RenderSystem.assertOnRenderThread();
        if (instance != null) instance.bridge.releaseTarget(target);
    }
    public <T> T withFrameAccess(Function<BorrowedFrame,T> action) { RenderSystem.assertOnRenderThread();return bridge.withFrameAccess(target(),action); }
    /** Host-side raw context lease; never execute Minecraft rendering inside a Skija pass. */
    public <T> T withContext(Function<io.github.humbleui.skija.DirectContext,T> action) {
        RenderSystem.assertOnRenderThread();
        return usesVulkan() ? vulkan().withContext(action) : bridge.withContext(action);
    }
    /** @see SkijaRenderBridge#withTextureResources(Function) */
    public <T> T withTextureResources(Function<SkijaRenderBridge.TextureResources,T> action) {
        RenderSystem.assertOnRenderThread();
        return bridge.withTextureResources(action);
    }
    public void prepare() {
        RenderSystem.assertOnRenderThread();
        if (RenderSystem.tryGetDevice() == null) return;
        if (usesVulkan()) vulkan();
        else bridge.prepare(target());
    }

    public Image captureFrame() {
        RenderSystem.assertOnRenderThread();
        if (usesVulkan()) {
            var host = Minecraft.getInstance().gameRenderer.mainRenderTarget();
            return vulkan().capture(host.getColorTexture(), ColorAlphaType.OPAQUE);
        }
        return bridge.captureFrame(target());
    }

    private static FramebufferTarget target() {
        return framebuffer(Minecraft.getInstance().gameRenderer.mainRenderTarget());
    }
    static FramebufferTarget framebuffer(RenderTarget target) {
        if (!(target.getColorTexture() instanceof GlTexture color)) {
            throw new IllegalStateException("Expected a Minecraft OpenGL color target");
        }
        int framebuffer = OpenGlAccess.framebuffer(color, target.getDepthTexture());
        return new FramebufferTarget(target, framebuffer, color.glId(), target.width, target.height);
    }
    public void vanillaPass(Runnable painter) {
        RenderSystem.assertOnRenderThread();
        if (usesVulkan()) {
            vulkan().beforeHostWork();
            painter.run();
        } else bridge.vanillaPass(painter);
    }
    public void invalidate() { RenderSystem.assertOnRenderThread();SkijaRenderBridge.assertOutsideSkijaPass();if(vulkan!=null)vulkan.beforeHostWork();if(itemIcons!=null)itemIcons.invalidate();if(backdrop!=null)backdrop.invalidate();bridge.invalidate(); }
    /**
     * Client shutdown: release a bridge that was actually created. Never makes
     * one, so a session that never drew does not pay for native setup at exit.
     * Must run on the render thread while the GL context is still current.
     */
    public static void releaseIfOpen() {
        RenderSystem.assertOnRenderThread();
        MinecraftRenderBridge current=instance;
        if(current==null) return;
        try { current.close(); }
        catch(RuntimeException|Error failure) {
            if (instance == current) {
                try {
                    current.closeBackdropAndBridge();
                } catch (RuntimeException | Error cleanup) {
                    failure.addSuppressed(cleanup);
                }
                instance = null;
            }
            System.getLogger("atomlib.render").log(System.Logger.Level.WARNING,
                    "AtomLib render bridge failed to close during client shutdown",failure);
        }
    }
    @Override public void close() {
        RenderSystem.assertOnRenderThread();
        SkijaRenderBridge.assertOutsideSkijaPass();
        var icons = itemIcons;
        itemIcons = null;
        try {
            try {
                try { bridge.closeHosts(); }
                finally { if (icons != null) icons.close(); }
            } finally {
                closeBackdropAndBridge();
            }
        } finally {
            if (instance == this) instance = null;
        }
    }

    private void closeBackdropAndBridge() {
        try {
            if (backdrop != null) {
                backdrop.close();
                backdrop = null;
            }
        } finally {
            try {
                try {
                    if (vulkan != null) vulkan.close();
                } finally {
                    bridge.close();
                }
            } finally {
                runtime.close();
            }
        }
    }
}
