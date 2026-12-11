// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.RuntimeHandle;
import com.atom.lib.natives.ClientNatives;
import com.atom.lib.render.CustomPainter;
import com.atom.lib.render.RenderSession;
import io.github.humbleui.skija.BackendRenderTarget;
import io.github.humbleui.skija.BackendState;
import io.github.humbleui.skija.BackendTexture;
import io.github.humbleui.skija.ColorAlphaType;
import io.github.humbleui.skija.ColorSpace;
import io.github.humbleui.skija.ColorType;
import io.github.humbleui.skija.ContentChangeMode;
import io.github.humbleui.skija.DirectContext;
import io.github.humbleui.skija.GLTextureInfo;
import io.github.humbleui.skija.Surface;
import io.github.humbleui.skija.SurfaceOrigin;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import java.util.HashMap;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.ToLongFunction;
import java.util.concurrent.atomic.AtomicReference;
import io.github.humbleui.skija.Image;
import static org.lwjgl.opengl.GL33C.*;

/**
 * Owns one Skija DirectContext on one render thread and one native OpenGL context. The
 * framebuffer and its Canvas are borrowed; the host retains attachment ownership.
 */
public final class SkijaRenderBridge implements AutoCloseable {
    private static final Map<Long,SkijaRenderBridge> OWNERS = new HashMap<>();
    private static final boolean USE_MINECRAFT_GL = SkijaGlEntrypoints.enabled();
    private static final ThreadLocal<Boolean> PAINTING = ThreadLocal.withInitial(() -> false);
    /**
     * P0-1: all 11 effective GL state bits of skija-shared 0.143.18
     * BackendState.java (GL_RENDER_TARGET..GL_MISC, values 1..1024; GL_ALL=65535).
     *
     * <p>Evidence, not an assumption: a 7-bit whitelist was measured in real GL
     * (logs/i1-evidence-7bit.log, FastStateOptimizationTest.dirtyStateEvidenceAcrossVanillaAndSkijaPasses,
     * 6 vanilla&lt;-&gt;Skija rounds dirtying stencil func/op, GL_MULTISAMPLE,
     * GL_DITHER/GL_FRAMEBUFFER_SRGB and depth/cull/polygon/line, with a
     * stencil-backed non-rect clip). It produced differing_pixels=9216 (the
     * whole 48x48 frame) and max_channel_delta=255 against resetGLAll().
     * GL_MSAA_ENABLE / GL_STENCIL / GL_FIXED_FUNCTION / GL_MISC are therefore
     * NOT safe to leave cached, and offscreen GL cannot prove any smaller
     * whitelist safe. OR=2047 covers every effective bit, so this is
     * equivalent to resetGLAll(): P0-1 has NO performance benefit. Kept as an
     * explicit whitelist (rather than GL_ALL) so the full bit set is auditable.
     */
    private static final BackendState[] FAST_RESET_STATES = {
        BackendState.GL_RENDER_TARGET, BackendState.GL_TEXTURE_BINDING,
        BackendState.GL_VIEW, BackendState.GL_BLEND, BackendState.GL_MSAA_ENABLE,
        BackendState.GL_VERTEX, BackendState.GL_STENCIL, BackendState.GL_PIXEL_STORE,
        BackendState.GL_PROGRAM, BackendState.GL_FIXED_FUNCTION, BackendState.GL_MISC
    };
    /** Default false = legacy path. Toggle with -Datomlib.bridge.fastState=true or setFastState. */
    private static volatile boolean fastState = Boolean.getBoolean("atomlib.bridge.fastState");
    /** Package-private probe for the A/B tests; not part of the public API. */
    private static volatile int lastResetFlags;

    static boolean fastState() { return fastState; }
    static void setFastState(boolean value) { fastState = value; }
    static int lastResetFlags() { return lastResetFlags; }
    /** Guard for library Raw GL services sharing this context. */
    public static void assertOutsideSkijaPass(){if(PAINTING.get())throw new IllegalStateException("Raw GL cannot run inside a Skija pass");}
    private final RuntimeHandle runtime;
    private final ToLongFunction<String> glResolver;
    private final Thread thread = Thread.currentThread();
    private final Object textureOwnerIdentity = new Object();
    private DirectContext context;
    private boolean minecraftGlContext;
    private GLCapabilities capabilities;
    private long window;
    private BackendRenderTarget backend;
    private Surface surface;
    private RenderSession session;
    private FramebufferTarget current;
    private boolean invalidated, closed;

    public SkijaRenderBridge(RuntimeHandle runtime) {
        this(runtime, null);
    }

    SkijaRenderBridge(RuntimeHandle runtime, ToLongFunction<String> glResolver) {
        this.runtime=Objects.requireNonNull(runtime);
        this.glResolver=glResolver;
        runtime.requireOpen();
    }

    /** Borrow one frame synchronously, with the same save/flush/state guard as drawing. */
    public <T> T withFrameAccess(FramebufferTarget target,Function<BorrowedFrame,T> action) {
        Objects.requireNonNull(action);
        AtomicReference<T> result=new AtomicReference<>();
        drawFrame(target,(canvas,frame) -> result.set(action.apply(frame)));
        return result.get();
    }
    /**
     * Run a host-side operation that needs the bridge-owned DirectContext while
     * no Skija pass is active. The reference is valid only for this callback:
     * hosts may synchronously prepare or borrow GL resources here, but must
     * not retain a second renderer owner or cross GL contexts.
     */
    public <T> T withContext(Function<DirectContext,T> action) {
        Objects.requireNonNull(action);
        requireThreadAndOpen();runtime.requireOpen();requireOutsidePass();requireContext();
        try(GlStateScope scope=GlStateScope.capture()) {
            scope.normalizePixelTransfer();
            ensureContext();
            return action.apply(context);
        }
    }

    /**
     * Prepare Skija texture resources outside a drawing pass. The callback may use
     * the lease and close its own borrowed Skija images. Keep native GL and host
     * rendering between leases, so each lease restores the state at its own entry.
     */
    public <T> T withTextureResources(Function<TextureResources,T> action) {
        Objects.requireNonNull(action);
        requireThreadAndOpen();runtime.requireOpen();requireOutsidePass();requireContext();
        PAINTING.set(true);
        try(GlStateScope scope=GlStateScope.captureSkia()) {
            glActiveTexture(GL_TEXTURE0);
            scope.normalizePixelTransfer();
            ensureContext();
            context.resetGLAll();
            TextureResources resources=new TextureResources(this, null);
            try { return action.apply(resources); }
            finally { resources.bridge=null; }
        } finally { PAINTING.remove(); }
    }

    /** Borrow texture resources within an existing synchronous draw and its GL guard. */
    public <T> T withTextureResources(BorrowedFrame frame, Function<TextureResources, T> action) {
        Objects.requireNonNull(action);
        requireThreadAndOpen();
        runtime.requireOpen();
        requireContext();
        if (!PAINTING.get() || frame.context() != context) {
            throw new IllegalStateException("The frame does not belong to this active Skija bridge");
        }
        TextureResources resources = new TextureResources(this, frame);
        try {
            return action.apply(resources);
        } finally {
            resources.bridge = null;
            resources.frame = null;
        }
    }

    /** Synchronous lease for submission and RGBA8 texture borrowing. */
    public static final class TextureResources {
        private final Thread owner=Thread.currentThread();
        private SkijaRenderBridge bridge;
        private BorrowedFrame frame;

        private TextureResources(SkijaRenderBridge bridge, BorrowedFrame frame) {
            this.bridge = bridge;
            this.frame = frame;
        }

        /** Stable, retainable identity token for the lifetime of this bridge's context. */
        public Object ownerIdentity() { return requireActive().textureOwnerIdentity; }

        /** Submit queued sampling before retiring previously borrowed images. */
        public void flush() { submitTextureReads(requireActive().context); }

        /**
         * Transfer an image to the enclosing frame. Its backing texture must
         * stay unchanged until command submission. Images recorded for a
         * later frame need independent backing storage. Runs onSubmit after
         * successful submission and closes the transferred image on exit.
         */
        public void releaseAfterFrameSubmit(Image image, Runnable onSubmit) {
            requireActive();
            if (frame == null) throw new IllegalStateException("No active Skija frame");
            frame.releaseAfterSubmit(Objects.requireNonNull(image), Objects.requireNonNull(onSubmit));
        }

        /**
         * Borrow a completed, non-mipmapped, premultiplied GL_TEXTURE_2D.
         * Close the returned image on the render thread. Keep the texture live
         * and unchanged until onRelease runs. The callback may enqueue retirement
         * for later host-side GL deletion, which must happen outside the lease.
         */
        public Image borrowRgba8Texture(int width,int height,int texture,Runnable onRelease) {
            DirectContext context=requireActive().context;
            Objects.requireNonNull(onRelease);
            try(BackendTexture backend=BackendTexture.makeGL(width,height,false,
                    new GLTextureInfo(GL_TEXTURE_2D,texture,GL_RGBA8))) {
                return Image.borrowTextureFrom(context,backend,SurfaceOrigin.BOTTOM_LEFT,
                        ColorType.RGBA_8888,ColorAlphaType.PREMUL,null,onRelease);
            }
        }

        private SkijaRenderBridge requireActive() {
            if(Thread.currentThread()!=owner) throw new IllegalStateException("Texture resources belong to their render thread");
            if(bridge==null) throw new IllegalStateException("Texture resource callback has ended");
            bridge.requireContext();
            return bridge;
        }
    }

    /** Ensure target identity and size are current; does not transfer any native handle. */
    public void prepare(FramebufferTarget target) { withFrameAccess(target,frame -> null); }
    /** Returned Image is owned by the caller, who must close it on the render thread. */
    public Image captureFrame(FramebufferTarget target) {
        return withFrameAccess(target,frame -> frame.surface().makeImageSnapshot());
    }

    public void draw(FramebufferTarget target, CustomPainter painter) {
        Objects.requireNonNull(painter);
        drawFrame(target,(canvas,frame) -> painter.paint(canvas));
    }

    public void drawFrame(FramebufferTarget target,BorrowedFramePainter painter) {
        drawFrame(target,painter,false);
    }

    /** Record to detached pictures and surfaces. The current host framebuffer is read-only. */
    public void recordFrame(FramebufferTarget fallback, BorrowedFramePainter painter) {
        requireThreadAndOpen();
        // A current wrapper for the main target may have stale dimensions after a resize.
        var target = current == null || invalidated || current.identity() == fallback.identity()
                ? fallback : current;
        drawFrame(target, painter, false, true);
    }

    // Package-private reference path for identical-draw FULL/SKIA regression and timing.
    void drawFrame(FramebufferTarget target,BorrowedFramePainter painter,boolean fullState) {
        drawFrame(target, painter, fullState, false);
    }

    private void drawFrame(FramebufferTarget target, BorrowedFramePainter painter, boolean fullState, boolean recording) {
        Objects.requireNonNull(target);Objects.requireNonNull(painter);
        requireThreadAndOpen();runtime.requireOpen();requireOutsidePass();
        requireContext();
        GlBridgeDiagnostics diagnostics = GlBridgeDiagnostics.start(fullState, recording);
        PAINTING.set(true);
        try {
            GlStateScope scope = captureFrameState(fullState, diagnostics);
            long restoreStarted = 0;
            try (scope) {
                try {
                    paintFrame(target, painter, recording, scope, diagnostics);
                } finally {
                    if (diagnostics != null) restoreStarted = System.nanoTime();
                }
            } finally {
                if (diagnostics != null) {
                    diagnostics.restoreNanos = System.nanoTime() - restoreStarted;
                    diagnostics.restoreNativeCalls = scope.restoreNativeCalls();
                }
            }
            if (diagnostics != null) diagnostics.success = true;
        } finally {
            PAINTING.remove();
            if (diagnostics != null) diagnostics.commit();
        }
    }

    private static GlStateScope captureFrameState(boolean fullState, GlBridgeDiagnostics diagnostics) {
        long started = diagnostics == null ? 0 : System.nanoTime();
        try {
            GlStateScope scope = fullState ? GlStateScope.capture() : GlStateScope.captureSkia();
            if (diagnostics != null) {
                diagnostics.captureNativeCalls = scope.captureNativeCalls();
                diagnostics.captureTextureUnits = scope.capturedTextureUnits();
                diagnostics.indexedTextureCapture = scope.usedIndexedTextureCapture();
            }
            return scope;
        } finally {
            if (diagnostics != null) diagnostics.captureNanos = System.nanoTime() - started;
        }
    }

    private void paintFrame(FramebufferTarget target, BorrowedFramePainter painter, boolean recording,
                            GlStateScope scope, GlBridgeDiagnostics diagnostics) {
        long normalizeStarted = diagnostics == null ? 0 : System.nanoTime();
        try {
            scope.normalizePixelTransfer(diagnostics);
        } finally {
            if (diagnostics != null) diagnostics.normalizeNanos = System.nanoTime() - normalizeStarted;
        }
        if (diagnostics != null) diagnostics.contextCreated = context == null;
        ensureContext();
        boolean fastReset = fastState;
        if (diagnostics != null) diagnostics.fastState = fastReset;
        long resetStarted = diagnostics == null ? 0 : System.nanoTime();
        try {
            if (fastReset) {
                int flags = 0;
                for (BackendState state : FAST_RESET_STATES) flags |= state.getValue();
                lastResetFlags = flags;
                context.reset(FAST_RESET_STATES);
            } else {
                context.resetGLAll();
            }
        } finally {
            if (diagnostics != null) diagnostics.resetNanos = System.nanoTime() - resetStarted;
        }
        if (invalidated || !sameTarget(target, current)) {
            if (diagnostics != null) diagnostics.targetRebuilt = true;
            // Rebuild binds a 2D attachment before Skia selects its scratch unit.
            glActiveTexture(GL_TEXTURE0);
            rebuild(target);
        }
        if (!recording) surface.notifyContentWillChange(ContentChangeMode.RETAIN);
        var frame = new BorrowedFrame(context, backend, surface);
        Throwable failure = null;
        try {
            session.paint(canvas -> {
                try { painter.paint(canvas, frame); }
                finally { frame.invalidate(); }
            });
        } catch (RuntimeException | Error e) {
            failure = e;
            throw e;
        } finally {
            frame.invalidate();
            try {
                submitFrame(frame, recording, diagnostics);
            } catch (RuntimeException | Error submitFailure) {
                if (failure == null) throw submitFailure;
                if (failure != submitFailure) failure.addSuppressed(submitFailure);
            }
        }
    }

    private void submitFrame(BorrowedFrame frame, boolean recording, GlBridgeDiagnostics diagnostics) {
        Throwable failure = null;
        long started = diagnostics == null ? 0 : System.nanoTime();
        try {
            boolean pendingImageReads = frame.hasPendingImages();
            if (diagnostics != null) diagnostics.pendingImageReads = pendingImageReads;
            // Borrowed textures may have been sampled by a detached surface.
            // Submit all of this context's work before releasing their images.
            if (pendingImageReads) submitTextureReads(context);
            else if (recording) context.flushAndSubmit(false);
            else context.flushAndSubmit(surface);
        } catch (RuntimeException | Error e) {
            failure = e;
            throw e;
        } finally {
            if (diagnostics != null) diagnostics.submitNanos = System.nanoTime() - started;
            frame.releasePendingImages(failure);
        }
    }

    private static void submitTextureReads(DirectContext context) {
        context.flush();
        if (!context.submit(false)) throw new IllegalStateException("Skija could not submit borrowed texture sampling");
    }

    /** Run host drawing only between fully flushed Skija passes. */
    public void vanillaPass(Runnable action) {
        Objects.requireNonNull(action);requireThreadAndOpen();requireOutsidePass();
        if(context!=null) requireContext();
        action.run();
    }

    /** Host calls this after reusing GL object names for a new attachment generation. */
    public void invalidate() {
        requireThreadAndOpen();requireOutsidePass();invalidated=true;
    }

    /** Drop the cached wrapper before its owner releases or resizes the framebuffer. */
    void releaseTarget(Object identity) {
        requireThreadAndOpen();
        requireOutsidePass();
        if (current == null || current.identity() != identity) return;
        requireContext();
        try (var state = GlStateScope.captureSkia()) {
            dropSurface();
        }
    }

    private void requireThreadAndOpen() {
        if(Thread.currentThread()!=thread) throw new IllegalStateException("Bridge belongs to the render thread that created it");
        if(closed) throw new IllegalStateException("Bridge is closed");
    }
    private static void requireOutsidePass() {
        if(PAINTING.get()) throw new IllegalStateException("Recursive Skija pass, vanilla drawing or lifecycle change inside a Skija pass");
    }
    private void requireContext() {
        long now=GlContext.current();
        if(now==0) throw new IllegalStateException("Bridge requires a current native OpenGL context");
        if(window!=0 && (now!=window || GL.getCapabilities()!=capabilities)) throw new IllegalStateException("Bridge belongs to another GL context; close it before destroying that context");
    }
    private void ensureContext() {
        if(context!=null) return;
        long now=GlContext.current();
        if (now == 0) throw new IllegalStateException("Bridge requires a current native OpenGL context");
        GLCapabilities currentCapabilities = GL.getCapabilities();
        synchronized(OWNERS) {
            SkijaRenderBridge other=OWNERS.get(now);
            if(other!=null && other!=this) throw new IllegalStateException("This GL context already has an AtomLib bridge");
            OWNERS.put(now,this);
        }
        try {
            if (USE_MINECRAFT_GL) {
                try {
                    context = SkijaGlEntrypoints.makeContext(currentCapabilities, glResolver);
                    minecraftGlContext = true;
                } catch (IllegalStateException failure) {
                    if (!missingHostResolver(failure)) throw failure;
                    System.getLogger("AtomLib").log(System.Logger.Level.WARNING,
                            "The host supplied a Skija native without the LWJGL resolver; using its default OpenGL interface");
                    context = DirectContext.makeGL();
                }
            } else {
                context = DirectContext.makeGL();
            }
            window = now;
            capabilities = currentCapabilities;
        } catch(RuntimeException | Error e) {
            synchronized(OWNERS) { OWNERS.remove(now,this); }
            if (USE_MINECRAFT_GL) {
                System.getLogger("AtomLib").log(System.Logger.Level.ERROR, "Skija Minecraft GL context creation failed", e);
            }
            throw e;
        }
        if (minecraftGlContext) {
            System.getLogger("AtomLib").log(System.Logger.Level.INFO,
                    "Created Skija Minecraft GL context via LWJGL (window={0}, renderer={1}, vendor={2}, version={3})",
                    Long.toHexString(window), glGetString(GL_RENDERER), glGetString(GL_VENDOR), glGetString(GL_VERSION));
        }
    }
    private static boolean missingHostResolver(IllegalStateException failure) {
        if (!ClientNatives.usesHostSkija() || !(failure.getCause() instanceof UnsatisfiedLinkError missing)) {
            return false;
        }
        String symbol = String.valueOf(missing.getMessage());
        return symbol.startsWith("Skija host supplied no ") || symbol.contains("DirectContext._nMakeGLWithResolver")
                || symbol.contains("DirectContext._nMakeGLWithWindowsModule");
    }

    private static boolean sameTarget(FramebufferTarget a,FramebufferTarget b) {
        return b!=null && a.identity()==b.identity() && a.framebuffer()==b.framebuffer() && a.colorTexture()==b.colorTexture() && a.width()==b.width() && a.height()==b.height();
    }
    private void rebuild(FramebufferTarget target) {
        // P0-2 limits cache is consulted only on the fast path. The legacy path
        // must not do this extra work (byte-for-byte identical to the original).
        if(fastState) GlStateScope.invalidateLimits();
        glBindFramebuffer(GL_FRAMEBUFFER,target.framebuffer());
        if(glCheckFramebufferStatus(GL_FRAMEBUFFER)!=GL_FRAMEBUFFER_COMPLETE) throw new IllegalArgumentException("Host framebuffer is incomplete");
        if(glGetFramebufferAttachmentParameteri(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE)!=GL_TEXTURE ||
            glGetFramebufferAttachmentParameteri(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME)!=target.colorTexture()) {
            throw new IllegalArgumentException("Framebuffer color attachment identity changed");
        }
        glBindTexture(GL_TEXTURE_2D,target.colorTexture());
        if(glGetTexLevelParameteri(GL_TEXTURE_2D,0,GL_TEXTURE_INTERNAL_FORMAT)!=GL_RGBA8 ||
            glGetTexLevelParameteri(GL_TEXTURE_2D,0,GL_TEXTURE_WIDTH)!=target.width() ||
            glGetTexLevelParameteri(GL_TEXTURE_2D,0,GL_TEXTURE_HEIGHT)!=target.height()) {
            throw new IllegalArgumentException("Initial bridge requires an RGBA8 2D color attachment with the reported physical size");
        }
        int samples=glGetInteger(GL_SAMPLES);
        int stencil=glGetFramebufferAttachmentParameteri(GL_FRAMEBUFFER,GL_STENCIL_ATTACHMENT,GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE)==GL_NONE ? 0
            : glGetFramebufferAttachmentParameteri(GL_FRAMEBUFFER,GL_STENCIL_ATTACHMENT,GL_FRAMEBUFFER_ATTACHMENT_STENCIL_SIZE);
        dropSurface();
        BackendRenderTarget nextBackend=BackendRenderTarget.makeGL(target.width(),target.height(),samples,stencil,target.framebuffer(),GL_RGBA8);
        try {
            Surface next=Surface.wrapBackendRenderTarget(context,nextBackend,SurfaceOrigin.BOTTOM_LEFT,ColorType.RGBA_8888,ColorSpace.getSRGB());
            backend=nextBackend;surface=next;session=new RenderSession(runtime,next.getCanvas());current=target;invalidated=false;
        } catch(RuntimeException | Error e) { nextBackend.close();throw e; }
    }
    private void dropSurface() {
        try { if(session!=null) session.close(); }
        finally {
            session=null;
            try { if(surface!=null) surface.close(); }
            finally {
                surface=null;
                try { if(backend!=null) backend.close(); }
                finally { backend=null;current=null; }
            }
        }
    }
    /** Must run before the host destroys its current GL context. Never closes the runtime. */
    @Override public void close() {
        if(Thread.currentThread()!=thread) throw new IllegalStateException("Bridge close must run on its render thread");
        if(closed) return;
        requireOutsidePass();
        if(context==null) { closed=true;return; }
        requireContext();
        try(GlStateScope scope=GlStateScope.capture()) {
            scope.normalizePixelTransfer();
            try { context.flushAndSubmit(false); }
            finally {
                try { dropSurface(); }
                finally {
                    try { context.close(); }
                    finally {
                        context=null;closed=true;
                        synchronized(OWNERS) { OWNERS.remove(window,this); }
                    }
                    if (minecraftGlContext) {
                        System.getLogger("AtomLib").log(System.Logger.Level.INFO,
                                "Closed Skija Minecraft GL context (window={0})", Long.toHexString(window));
                    }
                }
            }
        }
    }
}
