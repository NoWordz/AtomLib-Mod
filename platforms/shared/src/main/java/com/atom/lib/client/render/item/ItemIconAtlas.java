package com.atom.lib.client.render.item;
import com.atom.lib.client.render.*;
import io.github.humbleui.skija.Image;
import java.nio.ByteBuffer;
import java.util.*;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GLCapabilities;
import static org.lwjgl.opengl.GL33C.*;
/** Library-owned offscreen storage with one optional, immutable model batch key. */
public final class ItemIconAtlas implements AutoCloseable {
    public record Entry(String key,int pixelSize,boolean empty){public Entry{if(key==null||key.isBlank()||pixelSize<=0)throw new IllegalArgumentException("Invalid item icon request");}}
    public record Tile(String key,int x,int y,int size,boolean empty){}
    @FunctionalInterface public interface Pass {void draw(List<Tile> tiles,int width,int height);}
    @FunctionalInterface
    public interface VanillaModelPass {
        void draw(List<Tile> tiles, int width, int height, boolean replaceEntireAtlas);
    }
    private final SkijaRenderBridge bridge;
    private final Thread thread=Thread.currentThread();private final long window=GlContext.current();private final GLCapabilities capabilities=GL.getCapabilities();
    private int texture,fbo,depth,width,height,allocations;private long generation=1,lastFrame=Long.MIN_VALUE;private boolean closed;private ItemIconFrame active;
    private record StaticBatch(Object modelKey, List<Entry> requests, List<Tile> tiles, boolean vanillaModels) {}
    private StaticBatch staticBatch;
    private boolean samplesPending;
    public ItemIconAtlas(SkijaRenderBridge bridge){this.bridge=Objects.requireNonNull(bridge);check();}
    public static int pixels(float logicalSize,float pixelsPerUnit){if(!Float.isFinite(logicalSize)||!Float.isFinite(pixelsPerUnit)||logicalSize<=0||pixelsPerUnit<=0||logicalSize*pixelsPerUnit>Integer.MAX_VALUE)throw new IllegalArgumentException("Invalid icon density");return Math.max(1,(int)Math.ceil(logicalSize*pixelsPerUnit));}
    public int allocationCount(){check();return allocations;}
    long generation(){return generation;}
    int textureId(){return texture;}int framebufferId(){return fbo;}int depthId(){return depth;}
    void check(){if(closed||Thread.currentThread()!=thread||window==0||GlContext.current()!=window||GL.getCapabilities()!=capabilities)throw new IllegalStateException("Item icon atlas requires its live render context and thread");SkijaRenderBridge.assertOutsideSkijaPass();}
    // Painting a handle occurs inside a Skija pass; only owner/context validity applies there.
    void checkHandle(){if(closed||Thread.currentThread()!=thread||GlContext.current()!=window||GL.getCapabilities()!=capabilities)throw new IllegalStateException("Item icon frame belongs to another or closed context");}
    public ItemIconFrame prepare(List<Entry> requests,long frameId,Pass pass){
        return prepare(requests, frameId, null, pass);
    }

    /**
     * Equal non-null keys for equal requests certify that the native renderer would
     * produce identical pixels. Pass null for animated or otherwise uncertain items.
     */
    public ItemIconFrame prepare(List<Entry> requests, long frameId, Object modelKey, Pass pass) {
        return prepare(requests, frameId, modelKey, false, pass);
    }

    /** Use the full GL state scope and borrow the finished atlas during the supplied frame. */
    public ItemIconFrame prepare(List<Entry> requests, long frameId, Object modelKey, boolean borrowInFrame, Pass pass) {
        Objects.requireNonNull(pass);
        return prepare(requests, frameId, modelKey, (tiles, width, height, full) -> pass.draw(tiles, width, height),
                -1, -1, borrowInFrame);
    }

    /**
     * Known 1.21.11 vanilla shaders. The model list starts with the level identity.
     * When the same tiles stay in place, upload only newly appended tiles.
     */
    public ItemIconFrame prepareVanillaModels(List<Entry> requests, long frameId, List<?> models,
                                             int textureUnits, int uniformBindings, VanillaModelPass pass) {
        return prepareVanillaModels(requests, frameId, models, textureUnits, uniformBindings, false, pass);
    }

    public ItemIconFrame prepareVanillaModels(List<Entry> requests, long frameId, List<?> models,
                                             int textureUnits, int uniformBindings, boolean borrowInFrame,
                                             VanillaModelPass pass) {
        return prepare(requests, frameId, List.copyOf(models), pass, textureUnits, uniformBindings, borrowInFrame);
    }

    private ItemIconFrame prepare(List<Entry> requests, long frameId, Object modelKey, VanillaModelPass pass,
                                  int declaredTextureUnits, int declaredUniformBindings, boolean borrowInFrame) {
        boolean vanillaModels = declaredTextureUnits >= 0;
        check();Objects.requireNonNull(pass);requests=List.copyOf(requests);if(active!=null)throw new IllegalStateException("Close the previous ItemIconFrame before preparing another");if(frameId<=lastFrame)throw new IllegalArgumentException("Item icon frame IDs must increase");
        if (staticBatch != null && staticBatch.modelKey().equals(modelKey) && staticBatch.requests().equals(requests)) {
            return lease(frameId, borrowInFrame ? null : importTexture(), staticBatch.tiles(), staticBatch, borrowInFrame);
        }
        var keys=new HashSet<String>();int size=1,count=0;for(var request:requests){if(!keys.add(request.key()))throw new IllegalArgumentException("Duplicate item icon key: "+request.key());if(!request.empty()){size=Math.max(size,request.pixelSize());count++;}}
        int cell=size+4,cols=Math.max(1,(int)Math.ceil(Math.sqrt(count))),rows=Math.max(1,(count+cols-1)/cols);
        var tiles=new ArrayList<Tile>();int index=0;for(var request:requests){int n=request.empty()?0:index++;tiles.add(new Tile(request.key(),n%cols*cell+2,n/cols*cell+2,request.pixelSize(),request.empty()));}
        if (count == 0) return lease(frameId, null, tiles, null, false);
        int max=glGetInteger(GL_MAX_TEXTURE_SIZE);if(size>max-4)throw new IllegalArgumentException("Item icon exceeds GL_MAX_TEXTURE_SIZE");
        if((long)cols*cell>max||(long)rows*cell>max)throw new IllegalArgumentException("Visible item icon batch exceeds texture capacity");
        // A second small chat icon can use the same color/depth storage.
        int columns = vanillaModels && cols == 1 && (long) cell * 2 <= max ? 2 : cols;
        int needWidth = columns * cell, needHeight = rows * cell;
        int firstTile = vanillaModels && needWidth <= width && needHeight <= height
                ? appendedTileStart(requests, tiles, (List<?>) modelKey) : 0;
        boolean replaceEntireAtlas = firstTile == 0;
        // Frame leases submit their own samples before ending. General callbacks
        // may also read separately queued Skija output.
        if (!vanillaModels || samplesPending) {
            bridge.withTextureResources(this::submitSamples);
        }
        staticBatch = null;
        try (GlStateScope ignored = vanillaModels
                ? GlStateScope.captureVanillaItemModels(declaredTextureUnits, declaredUniformBindings)
                : GlStateScope.capture()) {
            ensureCapacity(needWidth, needHeight);
            glBindFramebuffer(GL_FRAMEBUFFER,fbo);glViewport(0,0,width,height);glDisable(GL_SCISSOR_TEST);
            glColorMask(true,true,true,true);glDepthMask(true);
            if (replaceEntireAtlas) {
                glClearColor(0,0,0,0);glClearDepth(1);glClear(GL_COLOR_BUFFER_BIT|GL_DEPTH_BUFFER_BIT);
            }
            glBindBuffer(GL_PIXEL_PACK_BUFFER,0);glBindBuffer(GL_PIXEL_UNPACK_BUFFER,0);
            for(int state:new int[]{GL_PACK_ROW_LENGTH,GL_PACK_IMAGE_HEIGHT,GL_PACK_SKIP_PIXELS,GL_PACK_SKIP_ROWS,GL_PACK_SKIP_IMAGES,GL_PACK_SWAP_BYTES,GL_PACK_LSB_FIRST,GL_UNPACK_ROW_LENGTH,GL_UNPACK_IMAGE_HEIGHT,GL_UNPACK_SKIP_PIXELS,GL_UNPACK_SKIP_ROWS,GL_UNPACK_SKIP_IMAGES,GL_UNPACK_SWAP_BYTES,GL_UNPACK_LSB_FIRST})glPixelStorei(state,0);
            glPixelStorei(GL_PACK_ALIGNMENT,1);glPixelStorei(GL_UNPACK_ALIGNMENT,1);
            pass.draw(List.copyOf(tiles.subList(firstTile, tiles.size())), width, height, replaceEntireAtlas);
            if(glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING)!=fbo)throw new IllegalStateException("Item renderer changed the owned framebuffer");
        }
        StaticBatch completed = modelKey == null ? null : new StaticBatch(modelKey, requests,
                List.copyOf(tiles), vanillaModels);
        var frame = lease(frameId, borrowInFrame ? null : importTexture(), tiles, completed, borrowInFrame);
        staticBatch = completed;
        return frame;
    }

    private int appendedTileStart(List<Entry> requests, List<Tile> tiles, List<?> models) {
        if (staticBatch == null || !staticBatch.vanillaModels()) return 0;
        int priorCount = staticBatch.requests().size();
        var priorModels = (List<?>) staticBatch.modelKey();
        if (priorCount >= requests.size() || models.size() <= priorModels.size()
                || !requests.subList(0, priorCount).equals(staticBatch.requests())
                || !tiles.subList(0, priorCount).equals(staticBatch.tiles())
                || !models.subList(0, priorModels.size()).equals(priorModels)) {
            return 0;
        }
        return priorCount;
    }

    private Image importTexture() {
        return bridge.withTextureResources(resources -> resources.borrowRgba8Texture(width, height, texture, () -> {}));
    }

    void paintInFrame(ItemIconFrame frame, BorrowedFrame borrowed, Runnable paint) {
        if (frame.image != null) throw new IllegalStateException("The item frame is already painting");
        bridge.withTextureResources(borrowed, resources -> {
            Image image = resources.borrowRgba8Texture(width, height, texture, () -> {});
            try {
                resources.releaseAfterFrameSubmit(image, () -> samplesPending = false);
            } catch (RuntimeException | Error failure) {
                try (image) { throw failure; }
            }
            samplesPending = true;
            frame.image = image;
            try {
                paint.run();
            } finally {
                frame.image = null;
            }
            return null;
        });
    }

    private ItemIconFrame lease(long frameId, Image image, List<Tile> tiles, StaticBatch batch, boolean borrowInFrame) {
        try {
            active = new ItemIconFrame(this, generation, image, tiles, batch, borrowInFrame);
            lastFrame = frameId;
            return active;
        } catch (RuntimeException | Error failure) {
            if (image != null) image.close();
            throw failure;
        }
    }
    private static int capacity(int need){int n=1;while(n<need)n*=2;return n;}
    // prepare already owns the full driver snapshot. Restore the host bindings
    // that the vanilla encoder can rely on before invoking the item pass.
    private void ensureCapacity(int needWidth, int needHeight) {
        if (texture != 0 && width >= needWidth && height >= needHeight) return;
        int max = glGetInteger(GL_MAX_TEXTURE_SIZE);
        int newWidth = Math.min(max, capacity(needWidth));
        int newHeight = Math.min(max, capacity(needHeight));
        int boundTexture = glGetInteger(GL_TEXTURE_BINDING_2D);
        int boundRenderbuffer = glGetInteger(GL_RENDERBUFFER_BINDING);
        int newTexture = 0, newFbo = 0, newDepth = 0;
        try {
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER, 0);
            glPixelStorei(GL_UNPACK_ROW_LENGTH, 0);
            glPixelStorei(GL_UNPACK_SKIP_ROWS, 0);
            glPixelStorei(GL_UNPACK_SKIP_PIXELS, 0);
            glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
            newTexture = glGenTextures();
            glBindTexture(GL_TEXTURE_2D, newTexture);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, newWidth, newHeight, 0,
                    GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer) null);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);

            newDepth = glGenRenderbuffers();
            glBindRenderbuffer(GL_RENDERBUFFER, newDepth);
            glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT24, newWidth, newHeight);
            newFbo = glGenFramebuffers();
            glBindFramebuffer(GL_FRAMEBUFFER, newFbo);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, newTexture, 0);
            glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, newDepth);
            glDrawBuffer(GL_COLOR_ATTACHMENT0);
            glReadBuffer(GL_COLOR_ATTACHMENT0);
            if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
                throw new IllegalStateException("Item icon framebuffer is incomplete");
            }

            drop();
            texture = newTexture;
            fbo = newFbo;
            depth = newDepth;
            width = newWidth;
            height = newHeight;
            newTexture = newFbo = newDepth = 0;
            allocations++;
            generation++;
        } finally {
            if (newFbo != 0) glDeleteFramebuffers(newFbo);
            if (newDepth != 0) glDeleteRenderbuffers(newDepth);
            if (newTexture != 0) glDeleteTextures(newTexture);
            glBindTexture(GL_TEXTURE_2D, boundTexture);
            glBindRenderbuffer(GL_RENDERBUFFER, boundRenderbuffer);
        }
    }

    void release(ItemIconFrame frame) {
        check();
        if (frame != active) throw new IllegalStateException("Item icon frame is not active");
        try {
            if (frame.image != null) {
                samplesPending = true;
                bridge.withTextureResources(resources -> {
                    try { return submitSamples(resources); }
                    finally { frame.image.close(); }
                });
            }
        } finally {
            try {
                if (frame.image != null && !frame.image.isClosed()) frame.image.close();
            } finally {
                frame.closed = true;
                active = null;
            }
        }
    }
    private void drop(){staticBatch=null;if(fbo!=0)glDeleteFramebuffers(fbo);if(depth!=0)glDeleteRenderbuffers(depth);if(texture!=0)glDeleteTextures(texture);texture=fbo=depth=width=height=0;}
    private Void submitSamples(SkijaRenderBridge.TextureResources resources) {
        resources.flush();
        samplesPending = false;
        return null;
    }

    public void invalidate() {
        check();
        finishSampling();
        retireStorage();
    }

    private void finishSampling() {
        if (active != null) release(active);
        if (samplesPending) bridge.withTextureResources(this::submitSamples);
    }

    private void retireStorage() {
        try (GlStateScope ignored = GlStateScope.capture()) {
            drop();
            generation++;
        }
    }

    public void close() {
        if (closed) return;
        check();
        try {
            finishSampling();
        } finally {
            // Deletion retires this atlas even when an abandoned Skija
            // context cannot submit. A live atlas never overwrites on failure.
            try { retireStorage(); }
            finally { closed = true; }
        }
    }
}
