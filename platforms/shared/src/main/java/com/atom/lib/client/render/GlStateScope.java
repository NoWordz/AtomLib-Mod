// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL44C;
import org.lwjgl.opengl.GLCapabilities;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.atomic.AtomicLong;
import static org.lwjgl.opengl.GL33C.*;

/**
 * A paired snapshot of core GL driver state. Uses no Blaze3D state mutator or
 * cache invalidation. Host object contents/lifetimes must not change in scope.
 *
 * <p>The snapshot boundary depends on the caller:
 * <ul>
 *   <li>{@link #capture()} keeps the full contract used by {@code withContext}
 *       and any arbitrary host GL caller.</li>
 *   <li>{@link #captureSkia()} serves the bridge's Skia-only drawing and texture leases and may
 *       use the slim boundary. The slim boundary drops the state families the
 *       Ganesh GL backend provably never writes (uniform-buffer bindings, clip
 *       distances, sample mask). Writing nothing means there is nothing to
 *       restore, so no state can leak. See {@code SlimSnapshotEvidenceTest} and
 *       {@code docs/evidence/gl-scope-slim-20261106.md}.</li>
 *   <li>{@link #captureVanillaItemModels(int,int)} keeps that full state except texture targets
 *       that the Minecraft 1.21.11 OpenGL command encoder cannot bind,
 *       and indexed UBO slots beyond the active item pipelines' declarations.</li>
 * </ul>
 *
 * <p>Per-draw-buffer state stays in both boundaries: the probe test shows that
 * Skia's global {@code glBlendFuncSeparate} clobbers values a host may have set
 * with {@code glBlendFuncSeparatei}, so it has to be restored explicitly.
 */
public final class GlStateScope implements AutoCloseable {
    private static final ThreadLocal<Deque<GlStateScope>> SCOPES = ThreadLocal.withInitial(ArrayDeque::new);
    /**
     * P0-2: GL implementation limits are constant for one (context, capabilities)
     * pair. They only decide array lengths; the actual state snapshot is still
     * captured and restored in full, so the legacy GL contract is unchanged.
     * Shared by bridge-owned rendering paths and the existing comparison mode.
     */
    private static final AtomicLong LIMIT_QUERY_COUNT = new AtomicLong();
    private static volatile Limits cachedLimits;
    record Driver(long context, GLCapabilities capabilities, boolean omitRectangle) {
        static Driver identify(long context, GLCapabilities capabilities, String version, String renderer) {
            // Exact GL strings from the crash report. Vulkan here describes ANGLE, not the game backend.
            boolean affected = "4.0.0 MobileGlues 2.0.1\u00b7Dev1".equals(version)
                    && "Mali-G76 | ANGLE | Vulkan 1.1.97 | OpenGL ES 3.2".equals(renderer);
            return new Driver(context, capabilities, affected);
        }
    }
    private static volatile Driver cachedDriver;
    private static final java.util.concurrent.atomic.AtomicBoolean reportedMobileGlues = new java.util.concurrent.atomic.AtomicBoolean();

    private static Driver driver(long context, GLCapabilities capabilities) {
        Driver cached = cachedDriver;
        if (cached != null && cached.context == context && cached.capabilities == capabilities) return cached;
        Driver fresh = Driver.identify(context, capabilities, glGetString(GL_VERSION), glGetString(GL_RENDERER));
        if (fresh.omitRectangle && reportedMobileGlues.compareAndSet(false, true)) {
            System.getLogger(GlStateScope.class.getName()).log(System.Logger.Level.INFO,
                    "MobileGlues 2.0.1 Dev1 with ANGLE/GLES 3.2: skipping rectangle texture queries and binds in FULL/SKIA (driver crash workaround)");
        }
        cachedDriver = fresh;
        return fresh;
    }

    record TexturePairs(int[] targets, int[] bindings) {
        TexturePairs withoutRectangle() {
            int[] keptTargets = new int[targets.length - 1];
            int[] keptBindings = new int[keptTargets.length];
            for (int i = 0, j = 0; i < targets.length; i++) {
                if (targets[i] == GL_TEXTURE_RECTANGLE) continue;
                keptTargets[j] = targets[i];
                keptBindings[j++] = bindings[i];
            }
            return new TexturePairs(keptTargets, keptBindings);
        }
    }

    private record SkiaTextures(Driver driver, int units, TexturePairs pairs,
                                boolean external) {}
    private static volatile SkiaTextures cachedSkiaTextures;

    /**
     * Slim boundary for the Skia-only path. Default on: the dropped families are
     * covered by a real-GL probe test, and the switch exists so a device A/B can
     * fall back to the pre-2026-11-06 boundary without a rebuild.
     */
    private static volatile boolean slimSnapshot = Boolean.parseBoolean(System.getProperty("atomlib.glscope.slim", "true"));
    /** Debug tripwire: capture the dropped families anyway, report instead of leaking. */
    private static volatile boolean VERIFY_SLIM = Boolean.getBoolean("atomlib.glscope.verify");
    private static volatile boolean logCalls = Boolean.getBoolean("atomlib.glscope.logCalls");
    /**
     * Experimental unit-count tier: {@code 0} keeps every Skia-reachable unit;
     * {@code 12} scans units 0..11 plus the last unit (Ganesh's scratch/upload
     * slot, GrGLGpu.cpp:3071-3080). Default keeps all units because a program
     * with more than 12 samplers would otherwise leave a binding behind.
     */
    private static volatile int SLIM_TEXTURE_UNITS = Integer.getInteger("atomlib.glscope.units", 0);
    private static volatile boolean indexedTextureCapture =
            Boolean.getBoolean("atomlib.glscope.indexedTextureCapture");
    private static volatile boolean batchSamplers = Boolean.getBoolean("atomlib.glscope.batchSamplers");
    private static final AtomicLong TOTAL_CAPTURE_CALLS = new AtomicLong();
    private static final AtomicLong TOTAL_RESTORE_CALLS = new AtomicLong();
    private static volatile int lastCaptureCalls, lastRestoreCalls;
    private static volatile String lastSlimViolation;

    static TexturePairs skiaPairs(boolean external, boolean omitRectangle) {
        int[] targets=external ? new int[]{GL_TEXTURE_2D,GL_TEXTURE_RECTANGLE,0x8D65} : new int[]{GL_TEXTURE_2D,GL_TEXTURE_RECTANGLE};
        int[] bindings=external ? new int[]{GL_TEXTURE_BINDING_2D,GL_TEXTURE_BINDING_RECTANGLE,0x8D67} : new int[]{GL_TEXTURE_BINDING_2D,GL_TEXTURE_BINDING_RECTANGLE};
        TexturePairs pairs = new TexturePairs(targets, bindings);
        return omitRectangle ? pairs.withoutRectangle() : pairs;
    }

    private static SkiaTextures skiaTextures(Driver driver) {
        SkiaTextures cached=cachedSkiaTextures;
        if(cached != null && cached.driver == driver) return cached;
        boolean external=false;
        for(int i=0,n=glGetInteger(GL_NUM_EXTENSIONS);i<n;i++)
            if("GL_OES_EGL_image_external".equals(glGetStringi(GL_EXTENSIONS,i))) external=true;
        // Skia da51f0d60e: GrGLCaps.cpp:496-497, GrGLGpu.h:524,
        // GrGLGpu.cpp:3015-3026,3062-3080. Includes the scratch/upload unit.
        // GrGLCaps.cpp:495-497 pins kMaxSaneSamplers to 32 in this Skia revision.
        SkiaTextures fresh=new SkiaTextures(driver, Math.min(32, glGetInteger(GL_MAX_TEXTURE_IMAGE_UNITS)),
                skiaPairs(external, driver.omitRectangle), external);
        cachedSkiaTextures=fresh;
        return fresh;
    }

    private static final class Limits {
        long context;
        GLCapabilities capabilities;
        int maxDrawBuffers, maxClipDistances, maxSampleMaskWords;
        int maxUniformBufferBindings, maxCombinedTextureImageUnits;
        boolean hasIndexedBlend, hasPipeline, hasSamplers;
    }

    /** Package-private probes for the A/B tests; not part of the public API. */
    static long limitQueryCount() { return LIMIT_QUERY_COUNT.get(); }
    static void invalidateLimits() { cachedLimits = null; }
    static boolean slimSnapshot() { return slimSnapshot; }
    static void setSlimSnapshot(boolean value) { slimSnapshot = value; }
    static void setVerifySlim(boolean value) { VERIFY_SLIM = value; }
    static boolean verifySlimEnabled() { return VERIFY_SLIM; }
    static void setLogCalls(boolean value) { logCalls = value; }
    static void setSlimTextureUnits(int value) { SLIM_TEXTURE_UNITS = value; }
    static int slimTextureUnits() { return SLIM_TEXTURE_UNITS; }
    static boolean indexedTextureCaptureEnabled() { return indexedTextureCapture; }
    static void setIndexedTextureCapture(boolean value) { indexedTextureCapture = value; }
    static boolean batchSamplersEnabled() { return batchSamplers; }
    static void setBatchSamplers(boolean value) { batchSamplers = value; }
    static int lastCaptureCalls() { return lastCaptureCalls; }
    static int lastRestoreCalls() { return lastRestoreCalls; }
    static long totalCaptureCalls() { return TOTAL_CAPTURE_CALLS.get(); }
    static long totalRestoreCalls() { return TOTAL_RESTORE_CALLS.get(); }
    static String lastSlimViolation() { return lastSlimViolation; }

    private static Limits cachedLimitsFor(long context, GLCapabilities capabilities) {
        Limits cached = cachedLimits;
        if (cached != null && cached.context == context && cached.capabilities == capabilities) return cached;
        Limits fresh = new Limits();
        fresh.context = context;
        fresh.capabilities = capabilities;
        fresh.maxDrawBuffers = glGetInteger(GL_MAX_DRAW_BUFFERS);
        fresh.maxClipDistances = glGetInteger(GL_MAX_CLIP_DISTANCES);
        fresh.maxSampleMaskWords = glGetInteger(GL_MAX_SAMPLE_MASK_WORDS);
        fresh.maxUniformBufferBindings = glGetInteger(GL_MAX_UNIFORM_BUFFER_BINDINGS);
        fresh.maxCombinedTextureImageUnits = glGetInteger(GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS);
        fresh.hasIndexedBlend = capabilities.OpenGL40 || capabilities.GL_ARB_draw_buffers_blend;
        fresh.hasPipeline = capabilities.OpenGL41 || capabilities.GL_ARB_separate_shader_objects;
        fresh.hasSamplers = capabilities.OpenGL33 || capabilities.GL_ARB_sampler_objects;
        LIMIT_QUERY_COUNT.addAndGet(5);
        cachedLimits = fresh;
        return fresh;
    }

    private static final int[] ENABLES = {
        GL_BLEND, GL_CULL_FACE, GL_DEPTH_TEST, GL_SCISSOR_TEST, GL_STENCIL_TEST,
        GL_DITHER, GL_MULTISAMPLE, GL_FRAMEBUFFER_SRGB, GL_RASTERIZER_DISCARD,
        GL_POLYGON_OFFSET_FILL, GL_SAMPLE_ALPHA_TO_COVERAGE, GL_SAMPLE_ALPHA_TO_ONE,
        GL_SAMPLE_COVERAGE, GL_SAMPLE_MASK, GL_PRIMITIVE_RESTART, GL_DEPTH_CLAMP,
        GL_TEXTURE_CUBE_MAP_SEAMLESS, GL_COLOR_LOGIC_OP,
        // Ganesh's onResetContext(kMisc) enables this and never restores it; the
        // real-GL probe (GlScopePixelProbe) caught the leak. It is core in 3.2.
        GL_VERTEX_PROGRAM_POINT_SIZE
    };
    private static final int[] TEXTURE_TARGETS = {
        GL_TEXTURE_1D, GL_TEXTURE_2D, GL_TEXTURE_3D, GL_TEXTURE_1D_ARRAY, GL_TEXTURE_2D_ARRAY,
        GL_TEXTURE_CUBE_MAP, GL_TEXTURE_RECTANGLE, GL_TEXTURE_BUFFER,
        GL_TEXTURE_2D_MULTISAMPLE, GL_TEXTURE_2D_MULTISAMPLE_ARRAY
    };
    private static final int[] TEXTURE_BINDINGS = {
        GL_TEXTURE_BINDING_1D, GL_TEXTURE_BINDING_2D, GL_TEXTURE_BINDING_3D, GL_TEXTURE_BINDING_1D_ARRAY, GL_TEXTURE_BINDING_2D_ARRAY,
        GL_TEXTURE_BINDING_CUBE_MAP, GL_TEXTURE_BINDING_RECTANGLE, GL_TEXTURE_BINDING_BUFFER,
        GL_TEXTURE_BINDING_2D_MULTISAMPLE, GL_TEXTURE_BINDING_2D_MULTISAMPLE_ARRAY
    };
    private static final TexturePairs FULL_NO_RECTANGLE = new TexturePairs(TEXTURE_TARGETS, TEXTURE_BINDINGS).withoutRectangle();
    private static final int[] ITEM_TEXTURE_TARGETS = {GL_TEXTURE_2D, GL_TEXTURE_CUBE_MAP, GL_TEXTURE_BUFFER};
    private static final int[] ITEM_TEXTURE_BINDINGS = {GL_TEXTURE_BINDING_2D, GL_TEXTURE_BINDING_CUBE_MAP, GL_TEXTURE_BINDING_BUFFER};
    private static final int[] UNIT_ZERO_2D_TEXTURE_UNITS = {0};
    private static final int[] UNIT_ZERO_2D_TEXTURE_TARGETS = {GL_TEXTURE_2D};
    private static final int[] UNIT_ZERO_2D_TEXTURE_BINDINGS = {GL_TEXTURE_BINDING_2D};
    private enum Boundary { FULL, SKIA, VANILLA_ITEM_MODELS, UNIT_ZERO_2D }
    private static final int[] PIXEL_STORES = {
        GL_PACK_ALIGNMENT, GL_PACK_ROW_LENGTH, GL_PACK_IMAGE_HEIGHT, GL_PACK_SKIP_PIXELS, GL_PACK_SKIP_ROWS, GL_PACK_SKIP_IMAGES, GL_PACK_SWAP_BYTES, GL_PACK_LSB_FIRST,
        GL_UNPACK_ALIGNMENT, GL_UNPACK_ROW_LENGTH, GL_UNPACK_IMAGE_HEIGHT, GL_UNPACK_SKIP_PIXELS, GL_UNPACK_SKIP_ROWS, GL_UNPACK_SKIP_IMAGES, GL_UNPACK_SWAP_BYTES, GL_UNPACK_LSB_FIRST
    };
    private static final int[] BUFFER_TARGETS = {
        GL_ARRAY_BUFFER, GL_COPY_READ_BUFFER, GL_COPY_WRITE_BUFFER, GL_PIXEL_PACK_BUFFER,
        GL_PIXEL_UNPACK_BUFFER, GL_UNIFORM_BUFFER, GL_TRANSFORM_FEEDBACK_BUFFER
    };
    private static final int[] BUFFER_BINDINGS = {
        GL_ARRAY_BUFFER_BINDING, GL_COPY_READ_BUFFER, GL_COPY_WRITE_BUFFER, GL_PIXEL_PACK_BUFFER_BINDING,
        GL_PIXEL_UNPACK_BUFFER_BINDING, GL_UNIFORM_BUFFER_BINDING, GL_TRANSFORM_FEEDBACK_BUFFER_BINDING
    };
    private final Thread owner = Thread.currentThread();
    private final long context = GlContext.current();
    private final GLCapabilities capabilities = GL.getCapabilities();
    /** True: the Skia-only boundary that omits state Ganesh never writes. */
    private final boolean slim;
    /** True when the slim path also captured the omitted families to report leaks. */
    private final boolean verifySlim;
    private final int drawFbo, readFbo, readBuffer, renderbuffer, program, vao, elementBuffer, activeTexture;
    private final float[] backdropViewport;
    private final int[] viewport, scissor, colorMask, blend, stencilFront, stencilBack, drawBuffers;
    private final int[] buffers, pixelStores;
    /** Null when the slim boundary omitted the family. Otherwise the full snapshot. */
    private final int[] sampleMasks, uniformBuffers;
    private final long[] uniformOffsets, uniformSizes;
    private final boolean[] enables, clipDistances, drawBlendEnabled;
    private final int[][] drawColorMasks, drawBlendFunctions;
    /** True when every draw buffer carries the same values as the global state. */
    private final boolean indexedUniform;
    /** Snapshot in texture-unit order, with one slot per target in each unit. */
    private final int[] textures;
    private final int[] textureTargets;
    /** Binding enums matching {@link #textureTargets}, in the same order. */
    private final int[] textureBindingNames;
    /** Actual texture unit indices covered by this snapshot (order preserved). */
    private final int[] textureUnits;
    /** Units the slim tier skipped; only non-empty when verify mode reads them. */
    private final int[] unwatchedUnits;
    private final int[] samplers;
    private final boolean hasSamplers, hasPipeline, hasIndexedBlend;
    private final boolean restoreSamplersInBatch;
    private final boolean usedIndexedTextureCapture;
    private final int pipeline;
    private final float[] blendColor, clearColor;
    private final double[] depthRange;
    private final boolean depthMask, sampleInvert;
    private final int depthFunc, cullFace, frontFace, polygonMode, clearStencil, primitiveRestart;
    private final float polygonOffsetFactor, polygonOffsetUnits, lineWidth, sampleCoverage;
    private final double clearDepth;
    /** Null on the legacy path: then every helper below performs the original glGet call. */
    private final Limits limits;
    private int calls, captureCalls, restoreCalls;
    private boolean closed;

    private int maxDrawBuffers() { if (limits != null) return limits.maxDrawBuffers; spend(1); return glGetInteger(GL_MAX_DRAW_BUFFERS); }
    private int maxClipDistances() { if (limits != null) return limits.maxClipDistances; spend(1); return glGetInteger(GL_MAX_CLIP_DISTANCES); }
    private int maxSampleMaskWords() { if (limits != null) return limits.maxSampleMaskWords; spend(1); return glGetInteger(GL_MAX_SAMPLE_MASK_WORDS); }
    private int maxUniformBufferBindings() { if (limits != null) return limits.maxUniformBufferBindings; spend(1); return glGetInteger(GL_MAX_UNIFORM_BUFFER_BINDINGS); }
    private int maxCombinedTextureImageUnits() { if (limits != null) return limits.maxCombinedTextureImageUnits; spend(1); return glGetInteger(GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS); }

    /** Counts driver entries so a device run can prove the boundary really shrank. */
    private void spend(int n) { calls += n; }

    /**
     * Unit indices this snapshot touches. The full boundary scans every unit;
     * the optional slim tier scans a low window plus the last unit, because
     * Ganesh binds its scratch/upload texture to {@code numTextureUnits()-1}.
     */
    private static int[] scanUnits(int unitCount,boolean limited) {
        if(!limited || SLIM_TEXTURE_UNITS<=0 || SLIM_TEXTURE_UNITS>=unitCount-1) return allUnits(unitCount);
        int low=Math.min(SLIM_TEXTURE_UNITS,unitCount);
        int[] units=new int[low+1];
        for(int i=0;i<low;i++) units[i]=i;
        units[low]=unitCount-1;
        return units;
    }

    private static int[] complement(int unitCount,int[] covered) {
        boolean[] seen=new boolean[unitCount];
        for(int unit:covered) if(unit>=0 && unit<unitCount) seen[unit]=true;
        int missing=0;
        for(boolean s:seen) if(!s) missing++;
        int[] out=new int[missing];
        for(int i=0,at=0;i<unitCount;i++) if(!seen[i]) out[at++]=i;
        return out;
    }

    private static int[] allUnits(int unitCount) {
        int[] units=new int[unitCount];
        for(int i=0;i<unitCount;i++) units[i]=i;
        return units;
    }

    private static int[] itemUnits(int deviceUnits, int declaredUnits, int activeUnit) {
        int count = Math.min(deviceUnits, declaredUnits);
        if (activeUnit < count) return allUnits(count);
        int[] units = new int[count + 1];
        for (int unit = 0; unit < count; unit++) units[unit] = unit;
        units[count] = activeUnit;
        return units;
    }

    private GlStateScope(Boundary boundary, int itemTextureUnits, int itemUniformBindings) {
        boolean skia = boundary == Boundary.SKIA;
        if (context == 0 || !capabilities.OpenGL32) throw new IllegalStateException("A current OpenGL 3.2+ context is required");
        limits = skia || boundary == Boundary.UNIT_ZERO_2D || SkijaRenderBridge.fastState()
                ? cachedLimitsFor(context, capabilities) : null;
        slim = skia && slimSnapshot;
        verifySlim = slim && VERIFY_SLIM;
        // The verify tripwire captures the omitted families so it can report a
        // leak instead of causing one; it is debug-only and off by default.
        boolean captureDropped = !slim || verifySlim;
        drawFbo=glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING);readFbo=glGetInteger(GL_READ_FRAMEBUFFER_BINDING);spend(2);
        renderbuffer = glGetInteger(GL_RENDERBUFFER_BINDING);
        spend(1);
        // Draw/read buffer selections belong to the bound framebuffer.
        // Ganesh (Skia da51f0d60e) switches FBOs without changing their
        // selections. The backdrop restores selections explicitly where it
        // touches a host FBO. Unknown host callbacks keep the full snapshot.
        if (captureDropped && boundary != Boundary.UNIT_ZERO_2D) {
            readBuffer = glGetInteger(GL_READ_BUFFER);
            drawBuffers = new int[drawFbo == 0 ? 1 : maxDrawBuffers()];
            for (int i = 0; i < drawBuffers.length; i++) drawBuffers[i] = glGetInteger(GL_DRAW_BUFFER0 + i);
            spend(1 + drawBuffers.length);
        } else {
            readBuffer = 0;
            drawBuffers = null;
        }
        if (boundary == Boundary.UNIT_ZERO_2D && (capabilities.OpenGL41 || capabilities.GL_ARB_viewport_array)) {
            backdropViewport = new float[4];
            org.lwjgl.opengl.GL41C.glGetFloati_v(GL_VIEWPORT, 0, backdropViewport);
            viewport = null;
            scissor = null; // The blur only toggles the index-zero enable.
            spend(1);
        } else {
            backdropViewport = null;
            viewport = ints(GL_VIEWPORT, 4);
            scissor = ints(GL_SCISSOR_BOX, 4);
            spend(2);
        }
        colorMask = ints(GL_COLOR_WRITEMASK, 4);
        spend(1);
        blend=new int[]{glGetInteger(GL_BLEND_SRC_RGB),glGetInteger(GL_BLEND_DST_RGB),glGetInteger(GL_BLEND_SRC_ALPHA),glGetInteger(GL_BLEND_DST_ALPHA),glGetInteger(GL_BLEND_EQUATION_RGB),glGetInteger(GL_BLEND_EQUATION_ALPHA)};spend(6);
        blendColor=floats(org.lwjgl.opengl.ARBImaging.GL_BLEND_COLOR,4);clearColor=floats(GL_COLOR_CLEAR_VALUE,4);spend(2);
        int drawCount=maxDrawBuffers();
        drawBlendEnabled=new boolean[drawCount];drawColorMasks=new int[drawCount][4];
        hasIndexedBlend=limits != null ? limits.hasIndexedBlend : (capabilities.OpenGL40 || capabilities.GL_ARB_draw_buffers_blend);
        drawBlendFunctions=hasIndexedBlend ? new int[drawCount][6] : null;
        int[] blendNames={GL_BLEND_SRC_RGB,GL_BLEND_DST_RGB,GL_BLEND_SRC_ALPHA,GL_BLEND_DST_ALPHA,GL_BLEND_EQUATION_RGB,GL_BLEND_EQUATION_ALPHA};
        // Non-indexed blend and color-mask queries already read draw buffer zero.
        for(int i=1;i<drawCount;i++) {
            drawBlendEnabled[i]=glIsEnabledi(GL_BLEND,i);glGetIntegeri_v(GL_COLOR_WRITEMASK,i,drawColorMasks[i]);
            spend(2);
            if(hasIndexedBlend) { for(int j=0;j<blendNames.length;j++) drawBlendFunctions[i][j]=glGetIntegeri(blendNames[j],i);spend(blendNames.length); }
        }
        if (boundary == Boundary.UNIT_ZERO_2D) {
            depthRange = null;
        } else {
            depthRange = new double[2];
            glGetDoublev(GL_DEPTH_RANGE, depthRange);
            spend(1);
        }
        depthMask=glGetBoolean(GL_DEPTH_WRITEMASK);depthFunc=glGetInteger(GL_DEPTH_FUNC);clearDepth=glGetDouble(GL_DEPTH_CLEAR_VALUE);spend(3);
        cullFace=glGetInteger(GL_CULL_FACE_MODE);frontFace=glGetInteger(GL_FRONT_FACE);polygonMode=ints(GL_POLYGON_MODE,2)[0];spend(3);
        polygonOffsetFactor=glGetFloat(GL_POLYGON_OFFSET_FACTOR);polygonOffsetUnits=glGetFloat(GL_POLYGON_OFFSET_UNITS);lineWidth=glGetFloat(GL_LINE_WIDTH);spend(3);
        clearStencil=glGetInteger(GL_STENCIL_CLEAR_VALUE);primitiveRestart=glGetInteger(GL_PRIMITIVE_RESTART_INDEX);spend(2);
        stencilFront=stencil(false);stencilBack=stencil(true);spend(14);
        enables = new boolean[ENABLES.length];
        for (int i = 0; i < ENABLES.length; i++) {
            int cap = ENABLES[i];
            enables[i] = backdropViewport != null && cap == GL_SCISSOR_TEST ? glIsEnabledi(cap, 0) : glIsEnabled(cap);
        }
        spend(ENABLES.length);
        clipDistances=captureDropped ? new boolean[maxClipDistances()] : null;
        if(clipDistances!=null) { for(int i=0;i<clipDistances.length;i++) clipDistances[i]=glIsEnabled(GL_CLIP_DISTANCE0+i);spend(clipDistances.length); }
        sampleCoverage=glGetFloat(GL_SAMPLE_COVERAGE_VALUE);sampleInvert=glGetBoolean(GL_SAMPLE_COVERAGE_INVERT);spend(2);
        sampleMasks=captureDropped ? new int[maxSampleMaskWords()] : null;
        if(sampleMasks!=null) { for(int i=0;i<sampleMasks.length;i++) sampleMasks[i]=glGetIntegeri(GL_SAMPLE_MASK_VALUE,i);spend(sampleMasks.length); }
        program=glGetInteger(GL_CURRENT_PROGRAM);vao=glGetInteger(GL_VERTEX_ARRAY_BINDING);elementBuffer=glGetInteger(GL_ELEMENT_ARRAY_BUFFER_BINDING);spend(3);
        hasPipeline=limits != null ? limits.hasPipeline : (capabilities.OpenGL41 || capabilities.GL_ARB_separate_shader_objects);
        pipeline=hasPipeline ? glGetInteger(org.lwjgl.opengl.GL41C.GL_PROGRAM_PIPELINE_BINDING) : 0;
        if(hasPipeline) spend(1);
        buffers=new int[BUFFER_BINDINGS.length];for(int i=0;i<buffers.length;i++) buffers[i]=glGetInteger(BUFFER_BINDINGS[i]);spend(buffers.length);
        pixelStores=new int[PIXEL_STORES.length];for(int i=0;i<pixelStores.length;i++) pixelStores[i]=glGetInteger(PIXEL_STORES[i]);spend(pixelStores.length);
        if(captureDropped && boundary != Boundary.UNIT_ZERO_2D) {
            int count = boundary == Boundary.VANILLA_ITEM_MODELS
                    ? Math.min(maxUniformBufferBindings(), itemUniformBindings) : maxUniformBufferBindings();
            uniformBuffers=new int[count];uniformOffsets=new long[count];uniformSizes=new long[count];
            for(int i=0;i<uniformBuffers.length;i++) {
                uniformBuffers[i]=glGetIntegeri(GL_UNIFORM_BUFFER_BINDING,i);
                // An unbound slot has no range. Its zero binding must still be restored.
                if(uniformBuffers[i]!=0) {
                    uniformOffsets[i]=glGetInteger64i(GL_UNIFORM_BUFFER_START,i);
                    uniformSizes[i]=glGetInteger64i(GL_UNIFORM_BUFFER_SIZE,i);
                    spend(2);
                }
            }
            spend(uniformBuffers.length);
        } else { uniformBuffers=null;uniformOffsets=null;uniformSizes=null; }
        activeTexture=glGetInteger(GL_ACTIVE_TEXTURE);spend(1);
        hasSamplers=limits != null ? limits.hasSamplers : (capabilities.OpenGL33 || capabilities.GL_ARB_sampler_objects);
        Driver driver = skia || boundary == Boundary.FULL ? driver(context, capabilities) : null;
        SkiaTextures profile = skia ? skiaTextures(driver) : null;
        textureTargets = switch (boundary) {
            case FULL -> driver.omitRectangle ? FULL_NO_RECTANGLE.targets : TEXTURE_TARGETS;
            case SKIA -> profile.pairs.targets;
            case VANILLA_ITEM_MODELS -> ITEM_TEXTURE_TARGETS;
            case UNIT_ZERO_2D -> UNIT_ZERO_2D_TEXTURE_TARGETS;
        };
        textureBindingNames = switch (boundary) {
            case FULL -> driver.omitRectangle ? FULL_NO_RECTANGLE.bindings : TEXTURE_BINDINGS;
            case SKIA -> profile.pairs.bindings;
            case VANILLA_ITEM_MODELS -> ITEM_TEXTURE_BINDINGS;
            case UNIT_ZERO_2D -> UNIT_ZERO_2D_TEXTURE_BINDINGS;
        };
        int unitCount = switch (boundary) {
            case SKIA -> profile.units;
            case UNIT_ZERO_2D -> 1;
            default -> maxCombinedTextureImageUnits();
        };
        int[] tierUnits = switch (boundary) {
            case VANILLA_ITEM_MODELS -> itemUnits(unitCount, itemTextureUnits, activeTexture - GL_TEXTURE0);
            case UNIT_ZERO_2D -> UNIT_ZERO_2D_TEXTURE_UNITS;
            default -> scanUnits(unitCount, slim);
        };
        // Verify mode captures every unit so a skipped unit cannot leak, and
        // then reports the ones the configured tier would have missed.
        textureUnits=verifySlim ? allUnits(unitCount) : tierUnits;
        unwatchedUnits=verifySlim ? complement(unitCount,tierUnits) : new int[0];
        textures = new int[textureUnits.length * textureBindingNames.length];
        samplers = new int[textureUnits.length];
        // A complete Skia snapshot covers 0..unitCount-1. A sparse tier must
        // restore each captured unit individually so it leaves the gap alone.
        restoreSamplersInBatch = skia && batchSamplers && hasSamplers
                && textureUnits.length > 1 && textureUnits.length == unitCount
                && (capabilities.OpenGL44 || capabilities.GL_ARB_multi_bind)
                && capabilities.glBindSamplers != 0;
        // ARB DSA adds indexed queries for the desktop binding enums. Keep the
        // external target and the separately controlled reduced-unit tier on the legacy path.
        usedIndexedTextureCapture = skia && indexedTextureCapture && !profile.external
                && tierUnits.length == unitCount && (capabilities.OpenGL45 || capabilities.GL_ARB_direct_state_access);
        if (usedIndexedTextureCapture) captureIndexedTextureBindings();
        else captureActiveTextureBindings();
        indexedUniform=indexedStateIsUniform();
        captureCalls=calls;calls=0;
        lastCaptureCalls=captureCalls;TOTAL_CAPTURE_CALLS.addAndGet(captureCalls);
        if(logCalls) System.out.println("[AtomLib] GlStateScope capture slim="+slim+" calls="+captureCalls);
        SCOPES.get().push(this);
    }

    private void captureIndexedTextureBindings() {
        for (int pos = 0; pos < textureUnits.length; pos++) {
            int unit = textureUnits[pos];
            int offset = pos * textureBindingNames.length;
            for (int i = 0; i < textureBindingNames.length; i++) {
                textures[offset + i] = glGetIntegeri(textureBindingNames[i], unit);
            }
            if (hasSamplers) samplers[pos] = glGetIntegeri(GL_SAMPLER_BINDING, unit);
            spend(textureBindingNames.length + (hasSamplers ? 1 : 0));
        }
    }

    private void captureActiveTextureBindings() {
        try {
            for (int pos = 0; pos < textureUnits.length; pos++) {
                int unit = textureUnits[pos];
                int offset = pos * textureBindingNames.length;
                glActiveTexture(GL_TEXTURE0 + unit);
                for (int i = 0; i < textureBindingNames.length; i++) {
                    textures[offset + i] = glGetInteger(textureBindingNames[i]);
                }
                if (hasSamplers) samplers[pos] = glGetIntegeri(GL_SAMPLER_BINDING, unit);
                spend(1 + textureBindingNames.length + (hasSamplers ? 1 : 0));
            }
        } finally {
            glActiveTexture(activeTexture);
            spend(1);
        }
    }

    /**
     * True when restoring the global blend/color-mask state is equivalent to
     * restoring each draw buffer: the per-buffer values equal the global ones.
     * Only then may {@link #close()} skip the indexed writes.
     */
    private boolean indexedStateIsUniform() {
        int[] globalMask = colorMask;
        int[] globalBlend = blend;
        for(int i=1;i<drawBlendEnabled.length;i++) {
            if(drawBlendEnabled[i] != enables[0]) return false;
            int[] mask = drawColorMasks[i];
            for(int c=0;c<4;c++) if((mask[c]!=0?1:0) != globalMask[c]) return false;
            if(hasIndexedBlend) {
                int[] f = drawBlendFunctions[i];
                for(int c=0;c<6;c++) if(f[c] != globalBlend[c]) return false;
            }
        }
        return true;
    }

    public static GlStateScope capture() {
        return capture(Boundary.FULL, 0, 0);
    }

    /** Only for controlled Skia operations; arbitrary host GL uses capture(). */
    static GlStateScope captureSkia() { return capture(Boundary.SKIA, 0, 0); }

    /** Fixed fullscreen triangle. Touches only unit zero / 2D and viewport zero, never changes the scissor box. */
    static GlStateScope captureLayer() { return capture(Boundary.UNIT_ZERO_2D, 0, 0); }

    /** For the built-in blur shaders, which only bind unit zero's 2D texture and sampler. */
    public static GlStateScope captureBackdrop() { return capture(Boundary.UNIT_ZERO_2D, 0, 0); }

    /** For 1.21.11 vanilla models submitted through GlDevice, GlCommandEncoder, and the item atlas. */
    public static GlStateScope captureVanillaItemModels(int declaredUnits, int uniformBindings) {
        return capture(Boundary.VANILLA_ITEM_MODELS, declaredUnits, uniformBindings);
    }

    private static GlStateScope capture(Boundary boundary, int itemTextureUnits, int itemUniformBindings) {
        if(!GlScopeDiagnostics.enabled()) return new GlStateScope(boundary, itemTextureUnits, itemUniformBindings);
        GlScopeDiagnostics event=new GlScopeDiagnostics();
        event.depth=SCOPES.get().size();
        event.startedAtNanos=System.nanoTime();
        try {
            GlStateScope scope=new GlStateScope(boundary, itemTextureUnits, itemUniformBindings);
            event.textureUnits=scope.textureUnits.length;
            event.textureTargets=scope.textureTargets.length;
            event.nativeCalls=scope.captureCalls;
            event.indexedTextureCapture=scope.usedIndexedTextureCapture;
            event.slim=scope.slim;
            event.success=true;
            return scope;
        } finally {
            event.captureNanos=System.nanoTime()-event.startedAtNanos;
            event.commit();
        }
    }

    private static int[] ints(int name,int size) { int[] a=new int[size];glGetIntegerv(name,a);return a; }
    private static float[] floats(int name,int size) { float[] a=new float[size];glGetFloatv(name,a);return a; }
    private static int[] stencil(boolean back) {
        return back ? new int[]{glGetInteger(GL_STENCIL_BACK_FUNC),glGetInteger(GL_STENCIL_BACK_REF),glGetInteger(GL_STENCIL_BACK_VALUE_MASK),glGetInteger(GL_STENCIL_BACK_WRITEMASK),glGetInteger(GL_STENCIL_BACK_FAIL),glGetInteger(GL_STENCIL_BACK_PASS_DEPTH_FAIL),glGetInteger(GL_STENCIL_BACK_PASS_DEPTH_PASS)}
            : new int[]{glGetInteger(GL_STENCIL_FUNC),glGetInteger(GL_STENCIL_REF),glGetInteger(GL_STENCIL_VALUE_MASK),glGetInteger(GL_STENCIL_WRITEMASK),glGetInteger(GL_STENCIL_FAIL),glGetInteger(GL_STENCIL_PASS_DEPTH_FAIL),glGetInteger(GL_STENCIL_PASS_DEPTH_PASS)};
    }
    private static void stencil(int face,int[] state) {
        glStencilFuncSeparate(face,state[0],state[1],state[2]);glStencilMaskSeparate(face,state[3]);glStencilOpSeparate(face,state[4],state[5],state[6]);
    }
    private static void enabled(int cap,boolean value) { if(value) glEnable(cap);else glDisable(cap); }

    /** Normalize just the pixel-transfer state that differs from the Skija baseline. */
    void normalizePixelTransfer() {
        normalizePixelTransfer(null);
    }

    void normalizePixelTransfer(GlBridgeDiagnostics diagnostics) {
        // A bound PBO makes Skija's JNI pixel pointers look like offsets.
        for (int i = 0; i < BUFFER_TARGETS.length; i++) {
            int target = BUFFER_TARGETS[i];
            if (buffers[i] != 0 && (target == GL_PIXEL_PACK_BUFFER || target == GL_PIXEL_UNPACK_BUFFER)) {
                glBindBuffer(target, 0);
                if (diagnostics != null) diagnostics.normalizeNativeCalls++;
            }
        }
        for (int i = 0; i < PIXEL_STORES.length; i++) {
            int state = PIXEL_STORES[i];
            int value = state == GL_PACK_ALIGNMENT || state == GL_UNPACK_ALIGNMENT ? 1 : 0;
            if (pixelStores[i] != value) {
                glPixelStorei(state, value);
                if (diagnostics != null) diagnostics.normalizeNativeCalls++;
            }
        }
    }

    int captureNativeCalls() { return captureCalls; }

    boolean usedIndexedTextureCapture() { return usedIndexedTextureCapture; }

    int capturedTextureUnits() { return textureUnits.length; }

    int restoreNativeCalls() { return restoreCalls; }

    @Override public void close() {
        if(Thread.currentThread()!=owner) throw new IllegalStateException("GL scope belongs to another thread");
        if(closed) return;
        if(GlContext.current()!=context || GL.getCapabilities()!=capabilities) throw new IllegalStateException("GL scope belongs to another context");
        Deque<GlStateScope> stack=SCOPES.get();
        if(stack.peek()!=this) throw new IllegalStateException("GL scopes must close in reverse order");
        if(verifySlim) verifyDroppedFamilies();
        if (drawBuffers == null && drawFbo == readFbo) {
            glBindFramebuffer(GL_FRAMEBUFFER, drawFbo);
            spend(1);
        } else {
            glBindFramebuffer(GL_DRAW_FRAMEBUFFER, drawFbo);
            if (drawBuffers != null) {
                if (drawFbo == 0) glDrawBuffer(drawBuffers[0]);
                else glDrawBuffers(drawBuffers);
            }
            glBindFramebuffer(GL_READ_FRAMEBUFFER, readFbo);
            if (drawBuffers != null) glReadBuffer(readBuffer);
            spend(drawBuffers == null ? 2 : 4);
        }
        glBindRenderbuffer(GL_RENDERBUFFER,renderbuffer);spend(1);
        if (backdropViewport != null) {
            org.lwjgl.opengl.GL41C.glViewportIndexedfv(0, backdropViewport);
            spend(1);
        } else {
            glViewport(viewport[0], viewport[1], viewport[2], viewport[3]);
            glScissor(scissor[0], scissor[1], scissor[2], scissor[3]);
            spend(2);
        }
        glColorMask(colorMask[0]!=0,colorMask[1]!=0,colorMask[2]!=0,colorMask[3]!=0);spend(1);
        glBlendFuncSeparate(blend[0],blend[1],blend[2],blend[3]);glBlendEquationSeparate(blend[4],blend[5]);glBlendColor(blendColor[0],blendColor[1],blendColor[2],blendColor[3]);spend(3);
        glDepthMask(depthMask);
        glDepthFunc(depthFunc);
        spend(2);
        if (depthRange != null) {
            glDepthRange(depthRange[0], depthRange[1]);
            spend(1);
        }
        glCullFace(cullFace);glFrontFace(frontFace);glPolygonMode(GL_FRONT_AND_BACK,polygonMode);glPolygonOffset(polygonOffsetFactor,polygonOffsetUnits);glLineWidth(lineWidth);spend(5);
        glClearColor(clearColor[0],clearColor[1],clearColor[2],clearColor[3]);glClearDepth(clearDepth);glClearStencil(clearStencil);spend(3);
        stencil(GL_FRONT,stencilFront);stencil(GL_BACK,stencilBack);spend(6);
        glPrimitiveRestartIndex(primitiveRestart);spend(1);
        for (int i = 0; i < ENABLES.length; i++) {
            int cap = ENABLES[i];
            if (backdropViewport != null && cap == GL_SCISSOR_TEST) {
                if (enables[i]) glEnablei(cap, 0);
                else glDisablei(cap, 0);
            } else {
                enabled(cap, enables[i]);
            }
        }
        spend(ENABLES.length);
        // Global glEnable/glColorMask/glBlendFunc update every draw buffer.
        // Restore the independent indexed values after the global state — but
        // only when the host actually had per-buffer differences.
        if(!indexedUniform) {
            for(int i=1;i<drawBlendEnabled.length;i++) {
                if(drawBlendEnabled[i]) glEnablei(GL_BLEND,i);else glDisablei(GL_BLEND,i);
                int[] mask=drawColorMasks[i];glColorMaski(i,mask[0]!=0,mask[1]!=0,mask[2]!=0,mask[3]!=0);
                spend(2);
                if(hasIndexedBlend) {
                    int[] b=drawBlendFunctions[i];
                    if(capabilities.OpenGL40) {
                        org.lwjgl.opengl.GL40C.glBlendFuncSeparatei(i,b[0],b[1],b[2],b[3]);org.lwjgl.opengl.GL40C.glBlendEquationSeparatei(i,b[4],b[5]);
                    } else {
                        org.lwjgl.opengl.ARBDrawBuffersBlend.glBlendFuncSeparateiARB(i,b[0],b[1],b[2],b[3]);org.lwjgl.opengl.ARBDrawBuffersBlend.glBlendEquationSeparateiARB(i,b[4],b[5]);
                    }
                    spend(2);
                }
            }
        }
        if(clipDistances!=null) { for(int i=0;i<clipDistances.length;i++) enabled(GL_CLIP_DISTANCE0+i,clipDistances[i]);spend(clipDistances.length); }
        glSampleCoverage(sampleCoverage,sampleInvert);spend(1);
        if(sampleMasks!=null) { for(int i=0;i<sampleMasks.length;i++) glSampleMaski(i,sampleMasks[i]);spend(sampleMasks.length); }
        if(hasPipeline) { org.lwjgl.opengl.GL41C.glBindProgramPipeline(pipeline);spend(1); }
        glUseProgram(program);glBindVertexArray(vao);spend(2);
        // The element binding is VAO state. VAO 0 cannot be modified in core GL.
        if(vao!=0) { glBindBuffer(GL_ELEMENT_ARRAY_BUFFER,elementBuffer);spend(1); }
        if(uniformBuffers!=null) {
            for(int i=0;i<uniformBuffers.length;i++) {
                if(uniformBuffers[i]!=0 && uniformSizes[i]>0) glBindBufferRange(GL_UNIFORM_BUFFER,i,uniformBuffers[i],uniformOffsets[i],uniformSizes[i]);
                else glBindBufferBase(GL_UNIFORM_BUFFER,i,uniformBuffers[i]);
            }
            spend(uniformBuffers.length);
        }
        for(int i=0;i<buffers.length;i++) glBindBuffer(BUFFER_TARGETS[i],buffers[i]);spend(buffers.length);
        for(int i=0;i<pixelStores.length;i++) glPixelStorei(PIXEL_STORES[i],pixelStores[i]);spend(pixelStores.length);
        boolean restorePerUnitSampler = hasSamplers && !restoreSamplersInBatch;
        for(int pos=0;pos<textureUnits.length;pos++) {
            glActiveTexture(GL_TEXTURE0+textureUnits[pos]);
            int offset = pos * textureTargets.length;
            for(int i=0;i<textureTargets.length;i++) glBindTexture(textureTargets[i],textures[offset + i]);
            if(restorePerUnitSampler) glBindSampler(textureUnits[pos],samplers[pos]);
            spend(1+textureTargets.length+(restorePerUnitSampler?1:0));
        }
        if (restoreSamplersInBatch) {
            GL44C.glBindSamplers(0, samplers);
            spend(1);
        }
        glActiveTexture(activeTexture);spend(1);
        closed=true;
        stack.pop(); // Keep the empty deque for the next pass on this thread.
        restoreCalls=calls;calls=0;
        lastRestoreCalls=restoreCalls;TOTAL_RESTORE_CALLS.addAndGet(restoreCalls);
        if(logCalls) System.out.println("[AtomLib] GlStateScope restore slim="+slim+" calls="+restoreCalls);
    }

    /**
     * Debug-only: read the slim-excluded families and report any value the pass
     * changed. Runs before the (verify-mode) restore, so the report reflects the
     * real leak a production slim scope would have caused.
     */
    private void verifyDroppedFamilies() {
        StringBuilder bad=new StringBuilder();
        if(uniformBuffers!=null) {
            for(int i=0;i<uniformBuffers.length;i++) {
                int binding=glGetIntegeri(GL_UNIFORM_BUFFER_BINDING,i);
                if(binding!=uniformBuffers[i]) bad.append("uboBinding[").append(i).append("]=").append(binding).append(" was ").append(uniformBuffers[i]).append(' ');
            }
            spend(uniformBuffers.length);
        }
        if(clipDistances!=null) {
            for(int i=0;i<clipDistances.length;i++) {
                boolean value=glIsEnabled(GL_CLIP_DISTANCE0+i);
                if(value!=clipDistances[i]) bad.append("clipDistance[").append(i).append("]=").append(value).append(' ');
            }
            spend(clipDistances.length);
        }
        if(sampleMasks!=null) {
            for(int i=0;i<sampleMasks.length;i++) {
                int value=glGetIntegeri(GL_SAMPLE_MASK_VALUE,i);
                if(value!=sampleMasks[i]) bad.append("sampleMask[").append(i).append("]=").append(value).append(' ');
            }
            spend(sampleMasks.length);
        }
        if(verifySlim && unwatchedUnits.length>0) {
            // Verify mode captured these units too (textureUnits is the identity
            // order there), so compare against the tier's blind spots before the
            // restore puts them back — a real leak is reported, not hidden.
            for(int unit:unwatchedUnits) {
                glActiveTexture(GL_TEXTURE0+unit);
                int offset = unit * textureBindingNames.length;
                for(int i=0;i<textureBindingNames.length;i++) {
                    int value=glGetInteger(textureBindingNames[i]);
                    if(value!=textures[offset + i]) bad.append("texture[").append(unit).append("][").append(i).append("]=").append(value).append(' ');
                }
                if(hasSamplers) {
                    int value=glGetIntegeri(GL_SAMPLER_BINDING,unit);
                    if(value!=samplers[unit]) bad.append("sampler[").append(unit).append("]=").append(value).append(' ');
                }
                spend(textureBindingNames.length+(hasSamplers?1:0));
            }
            glActiveTexture(activeTexture);spend(1);
        }
        lastSlimViolation=bad.isEmpty() ? null : "slim snapshot missed writes: "+bad;
        if(lastSlimViolation!=null) System.err.println("[AtomLib] "+lastSlimViolation);
    }
}
