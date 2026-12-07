package com.atom.lib.client.render.item;
import com.atom.lib.*;
import com.atom.lib.client.render.*;
import com.atom.lib.geometry.Rect;
import io.github.humbleui.skija.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import java.nio.file.*;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.opengl.GL33C.*;
/** Pure GL patterns only. These tests never create Minecraft or render ItemStack. */
class ItemIconHiddenGlTest extends HiddenGlFixture {
    private static void pattern(List<ItemIconAtlas.Tile> tiles,int w,int h){
        for(var tile:tiles){if(tile.empty())continue;glEnable(GL_SCISSOR_TEST);int x=tile.x(),y=h-tile.y()-tile.size(),s=tile.size();
            glScissor(x,y+s/2,s,s-s/2);glClearColor(1,0,0,1);glClear(GL_COLOR_BUFFER_BIT);
            glScissor(x,y,s,s/2);glClearColor(0,0,1,1);glClear(GL_COLOR_BUFFER_BIT);
            glScissor(x,y,1,s);glClearColor(0,0,0,0);glClear(GL_COLOR_BUFFER_BIT);
            glScissor(x+1,y,1,s);glClearColor(.5f,0,0,.5f);glClear(GL_COLOR_BUFFER_BIT);
        }
    }
    @Test void orientationTransparentEdgeAndExpiryAreRealGpuSamples()throws Exception{
        var target=framebuffer(32,32);
        try(var runtime=AtomLibRuntime.open("item-gl");var bridge=new SkijaRenderBridge(runtime);var atlas=new ItemIconAtlas(bridge)){
            try(var frame=atlas.prepare(List.of(new ItemIconAtlas.Entry("pattern",16,false)),1,ItemIconHiddenGlTest::pattern)){
                var icon=frame.icon("pattern");bridge.draw(target,c->{c.clear(0xff00ff00);icon.paint(c,new Rect(0,0,16,16),1);});
                assertArrayEquals(new int[]{255,0,0,255},pixel(target,8,28),"top is red");assertArrayEquals(new int[]{0,0,255,255},pixel(target,8,19),"bottom is blue");assertArrayEquals(new int[]{0,255,0,255},pixel(target,0,24),"transparent edge exposes green");
                var semi=pixel(target,1,24);assertTrue(Math.abs(semi[0]-128)<=1&&Math.abs(semi[1]-127)<=1&&semi[2]==0,"premultiplied translucent edge");
                var dir=java.nio.file.Path.of(System.getProperty("atomlib.itemIconEvidence"));Files.createDirectories(dir);
                var png=new java.awt.image.BufferedImage(32,32,java.awt.image.BufferedImage.TYPE_INT_ARGB);
                for(int y=0;y<32;y++)for(int x=0;x<32;x++){var rgba=pixel(target,x,y);png.setRGB(x,31-y,rgba[3]<<24|rgba[0]<<16|rgba[1]<<8|rgba[2]);}
                javax.imageio.ImageIO.write(png,"png",dir.resolve("pipeline-pattern-not-minecraft.png").toFile());
                frame.close();assertThrows(IllegalStateException.class,()->bridge.draw(target,c->icon.paint(c,new Rect(0,0,16,16),1)));
            }
        }
    }
    @Test void capacityReusesAndInvalidationReleasesStorageAndBorrow(){
        var target=framebuffer(16,16);
        try(var runtime=AtomLibRuntime.open("item-reuse");var bridge=new SkijaRenderBridge(runtime);var atlas=new ItemIconAtlas(bridge)){
            var requests=List.of(new ItemIconAtlas.Entry("a",16,false));
            try(var f=atlas.prepare(requests,1,ItemIconHiddenGlTest::pattern)){assertThrows(IllegalStateException.class,()->atlas.prepare(requests,2,ItemIconHiddenGlTest::pattern));bridge.draw(target,c->f.icon("a").paint(c,new Rect(0,0,16,16),1));assertArrayEquals(new int[]{255,0,0,255},pixel(target,8,12));}
            int texture=atlas.textureId();assertEquals(1,atlas.allocationCount());
            try(var f=atlas.prepare(requests,2,(tiles,w,h)->{glDisable(GL_SCISSOR_TEST);glClearColor(0,1,0,1);glClear(GL_COLOR_BUFFER_BIT);})){bridge.draw(target,c->f.icon("a").paint(c,new Rect(0,0,16,16),1));assertArrayEquals(new int[]{0,255,0,255},pixel(target,8,8),"same storage samples freshly drawn contents");}assertEquals(texture,atlas.textureId());assertEquals(1,atlas.allocationCount());
            int hostTexture = glGenTextures(), hostDepth = glGenRenderbuffers();
            int previousUnit = glGetInteger(GL_ACTIVE_TEXTURE);
            int hostUnit = GL_TEXTURE0 + 7;
            try {
                glActiveTexture(hostUnit);
                glBindTexture(GL_TEXTURE_2D, hostTexture);
                glBindRenderbuffer(GL_RENDERBUFFER, hostDepth);
                try (var frame = atlas.prepareVanillaModels(List.of(new ItemIconAtlas.Entry("b", 100, false)),
                        3, List.of("level", "model-b"), 3, 2, (tiles, width, height, full) -> {
                            assertEquals(hostUnit, glGetInteger(GL_ACTIVE_TEXTURE));
                            assertEquals(hostTexture, glGetInteger(GL_TEXTURE_BINDING_2D));
                            assertEquals(hostDepth, glGetInteger(GL_RENDERBUFFER_BINDING));
                            glBindTexture(GL_TEXTURE_2D, 0);
                            glActiveTexture(GL_TEXTURE0 + 1);
                            pattern(tiles, width, height);
                        })) {
                    assertEquals(hostUnit, glGetInteger(GL_ACTIVE_TEXTURE));
                    assertEquals(hostTexture, glGetInteger(GL_TEXTURE_BINDING_2D));
                    assertEquals(hostDepth, glGetInteger(GL_RENDERBUFFER_BINDING));
                }
                assertEquals(2, atlas.allocationCount());
                assertFalse(glIsTexture(texture));
            } finally {
                glDeleteTextures(hostTexture);
                glDeleteRenderbuffers(hostDepth);
                glActiveTexture(previousUnit);
            }
            var f=atlas.prepare(requests,4,ItemIconHiddenGlTest::pattern);var icon=f.icon("a");texture=atlas.textureId();int depth=atlas.depthId(),fbo=atlas.framebufferId();atlas.invalidate();assertFalse(glIsTexture(texture));assertFalse(glIsRenderbuffer(depth));assertFalse(glIsFramebuffer(fbo));assertThrows(IllegalStateException.class,()->icon.paint(null,new Rect(0,0,1,1),1));f.close();
        }
    }
    @Test void appendingStaticVanillaIconLeavesExistingTileAndStorageIntact() throws Exception {
        var first = new ItemIconAtlas.Entry("a", 16, false);
        var second = new ItemIconAtlas.Entry("b", 16, false);
        var target = framebuffer(32, 16);
        try (var runtime = AtomLibRuntime.open("item-append");
             var bridge = new SkijaRenderBridge(runtime); var atlas = new ItemIconAtlas(bridge)) {
            try (var icon = atlas.prepareVanillaModels(List.of(first), 1, List.of("level", "red"), 2, 2,
                    (tiles, width, height, full) -> {
                        assertTrue(full);
                        pattern(tiles, width, height);
                    })) {
                assertNotNull(icon.pixelIdentity());
            }
            try (var icons = atlas.prepareVanillaModels(List.of(first, second), 2,
                    List.of("level", "red", "green"), 2, 2, true, (tiles, width, height, full) -> {
                        assertFalse(full);
                        assertEquals(List.of("b"), tiles.stream().map(ItemIconAtlas.Tile::key).toList());
                        var tile = tiles.get(0);
                        glEnable(GL_SCISSOR_TEST);
                        glScissor(tile.x(), height - tile.y() - tile.size(), tile.size(), tile.size());
                        glClearColor(0, 1, 0, 1);
                        glClear(GL_COLOR_BUFFER_BIT);
                    })) {
                assertNull(icons.image);
                bridge.drawFrame(target, (canvas, frame) -> icons.paintInFrame(frame, () -> {
                    icons.icon("a").paint(canvas, new Rect(0, 0, 16, 16), 1);
                    icons.icon("b").paint(canvas, new Rect(16, 0, 16, 16), 1);
                }));
                assertNull(icons.image);
                assertArrayEquals(new int[]{255, 0, 0, 255}, pixel(target, 8, 12));
                assertArrayEquals(new int[]{0, 255, 0, 255}, pixel(target, 24, 8));
                assertEquals(1, atlas.allocationCount());
            }
            try (var icons = atlas.prepareVanillaModels(List.of(first, second), 3,
                    List.of("level", "changed", "green"), 2, 2, (tiles, width, height, full) -> {
                        assertTrue(full);
                        assertEquals(2, tiles.size());
                        pattern(tiles, width, height);
                    })) {
                assertNotNull(icons.pixelIdentity());
            }
        }
    }

    @Test void borrowedImagesSurviveUntilSubmissionEvenWhenPainterFails() {
        var target = framebuffer(32, 32);
        var request = List.of(new ItemIconAtlas.Entry("icon", 16, false));
        var failure = new IllegalArgumentException("paint interrupted");
        var image = new java.util.concurrent.atomic.AtomicReference<io.github.humbleui.skija.Image>();
        try (var runtime = AtomLibRuntime.open(); var bridge = new SkijaRenderBridge(runtime);
             var atlas = new ItemIconAtlas(bridge);
             var icons = atlas.prepareVanillaModels(request, 1, List.of("level", "red"),
                     2, 2, true, (tiles, width, height, replacement) -> pattern(tiles, width, height))) {
            assertSame(failure, assertThrows(IllegalArgumentException.class, () ->
                    bridge.drawFrame(target, (canvas, borrowed) -> {
                        icons.paintInFrame(borrowed, () -> {
                            image.set(icons.image);
                            icons.icon("icon").paint(canvas, new Rect(0, 0, 16, 16), 1);
                        });
                        assertFalse(image.get().isClosed(), "Keep the borrowed image until frame submission");
                        assertNull(icons.image, "The paint lease has still ended");
                        throw failure;
                    })));
            assertTrue(image.get().isClosed());
            assertArrayEquals(new int[]{255, 0, 0, 255}, pixel(target, 8, 24));
        }
    }

    @Test void detachedSnapshotKeepsOldIconAfterAtlasPixelsAreReplaced() {
        var target = framebuffer(32, 32);
        var request = List.of(new ItemIconAtlas.Entry("icon", 16, false));
        var snapshot = new java.util.concurrent.atomic.AtomicReference<Image>();
        var bounds = new Rect(4, 4, 16, 16);
        try (var runtime = AtomLibRuntime.open(); var bridge = new SkijaRenderBridge(runtime);
             var atlas = new ItemIconAtlas(bridge)) {
            try (var first = atlas.prepareVanillaModels(request, 1, List.of("level", "red"),
                    2, 2, true, (tiles, width, height, replacement) -> pattern(tiles, width, height))) {
                bridge.drawFrame(target, (canvas, borrowed) -> {
                    try (var detached = Surface.makeRenderTarget(borrowed.context(), false,
                            new ImageInfo(32, 32, ColorType.RGBA_8888, ColorAlphaType.PREMUL))) {
                        detached.getCanvas().clear(0);
                        first.paintInFrame(borrowed, () -> first.icon("icon").paint(detached.getCanvas(), bounds, 1));
                        snapshot.set(detached.makeImageSnapshot());
                    }
                });
            }
            try (var old = snapshot.get();
                 var second = atlas.prepareVanillaModels(request, 2, List.of("level", "green"),
                         2, 2, true, (tiles, width, height, replacement) -> {
                             glClearColor(0, 1, 0, 1);
                             glClear(GL_COLOR_BUFFER_BIT);
                         })) {
                bridge.drawFrame(target, (canvas, borrowed) ->
                        second.paintInFrame(borrowed, () -> second.icon("icon").paint(canvas, bounds, 1)));
                assertArrayEquals(new int[]{0, 255, 0, 255}, pixel(target, 8, 24));
                bridge.draw(target, canvas -> canvas.drawImage(old, 0, 0));
                assertArrayEquals(new int[]{255, 0, 0, 255}, pixel(target, 12, 24));
                assertEquals(1, atlas.allocationCount(), "The same backing storage was overwritten");
            }
        }
    }

    @Test void abandonedContextPreventsAtlasOverwriteButStillRetiresOnClose() {
        var target = framebuffer(32, 32);
        var request = List.of(new ItemIconAtlas.Entry("icon", 16, false));
        try (var runtime = AtomLibRuntime.open(); var bridge = new SkijaRenderBridge(runtime);
             var atlas = new ItemIconAtlas(bridge)) {
            int texture;
            try (var icons = atlas.prepareVanillaModels(request, 1, List.of("level", "old"),
                    2, 2, true, (tiles, width, height, replacement) -> pattern(tiles, width, height))) {
                texture = atlas.textureId();
                var failure = assertThrows(IllegalStateException.class, () ->
                        bridge.drawFrame(target, (canvas, frame) -> {
                            icons.paintInFrame(frame, () ->
                                    icons.icon("icon").paint(canvas, new Rect(0, 0, 16, 16), 1));
                            frame.context().abandon();
                        }));
                assertTrue(failure.getMessage().contains("could not submit"));
            }
            assertThrows(IllegalStateException.class, () ->
                    atlas.prepareVanillaModels(request, 2, List.of("level", "new"),
                            2, 2, true, (tiles, width, height, replacement) -> fail("pending atlas reused")));
            assertTrue(glIsTexture(texture));
            assertThrows(IllegalStateException.class, atlas::close);
            assertFalse(glIsTexture(texture));
            assertDoesNotThrow(atlas::close);
            assertEquals(GL_NO_ERROR, glGetError());
        }
    }

    @Test void failureRestoresFramebufferAndPollutedPixelTransfersAndCanRetry(){
        var target=framebuffer(16,16);int pack=glGenBuffers(),unpack=glGenBuffers();
        try(var runtime=AtomLibRuntime.open("item-failure");var bridge=new SkijaRenderBridge(runtime);var atlas=new ItemIconAtlas(bridge)){
            glBindFramebuffer(GL_FRAMEBUFFER,target.framebuffer());glBindBuffer(GL_PIXEL_PACK_BUFFER,pack);glBufferData(GL_PIXEL_PACK_BUFFER,4096,GL_STREAM_READ);glBindBuffer(GL_PIXEL_UNPACK_BUFFER,unpack);glBufferData(GL_PIXEL_UNPACK_BUFFER,4096,GL_STREAM_DRAW);glPixelStorei(GL_UNPACK_ROW_LENGTH,31);glPixelStorei(GL_UNPACK_SKIP_PIXELS,3);
            var request=List.of(new ItemIconAtlas.Entry("a",16,false));assertThrows(IllegalStateException.class,()->atlas.prepare(request,1,(t,w,h)->{assertEquals(0,glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING),"native pass sees no host PBO");assertEquals(0,glGetInteger(GL_UNPACK_ROW_LENGTH));glViewport(1,2,3,4);throw new IllegalStateException("native failed");}));
            assertEquals(target.framebuffer(),glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING));assertEquals(pack,glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING));assertEquals(unpack,glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING));assertEquals(31,glGetInteger(GL_UNPACK_ROW_LENGTH));assertEquals(3,glGetInteger(GL_UNPACK_SKIP_PIXELS));
            try(var f=atlas.prepare(request,1,ItemIconHiddenGlTest::pattern)){}
            assertThrows(IllegalArgumentException.class,()->atlas.prepare(List.of(request.get(0),request.get(0)),2,ItemIconHiddenGlTest::pattern));assertEquals(GL_NO_ERROR,glGetError());
        }finally{glBindBuffer(GL_PIXEL_PACK_BUFFER,0);glBindBuffer(GL_PIXEL_UNPACK_BUFFER,0);glDeleteBuffers(pack);glDeleteBuffers(unpack);}
    }
    @ParameterizedTest
    @ValueSource(booleans = {false, true})
    void identicalStaticModelReusesPixelsUntilChangedOrInvalidated(boolean borrowInFrame) throws Exception {
        var tiles = List.of(new ItemIconAtlas.Entry("diamond", 16, false));
        var target = framebuffer(16, 16);
        ItemIconAtlas.Pass red = (items, w, h) -> { glClearColor(1, 0, 0, 1); glClear(GL_COLOR_BUFFER_BIT); };
        ItemIconAtlas.Pass green = (items, w, h) -> { glClearColor(0, 1, 0, 1); glClear(GL_COLOR_BUFFER_BIT); };
        ItemIconAtlas.Pass unexpected = (items, w, h) -> fail("unchanged model repainted");
        try (var runtime = AtomLibRuntime.open("item-static-model");
             var bridge = new SkijaRenderBridge(runtime); var atlas = new ItemIconAtlas(bridge)) {
            Object redPixels;
            try (var frame = atlas.prepare(tiles, 1L, "model-a", borrowInFrame, red)) {
                redPixels = frame.pixelIdentity();
                assertNotNull(redPixels);
                drawStaticIcon(bridge, target, frame, borrowInFrame);
            }
            try (var frame = atlas.prepare(tiles, 2L, "model-a", borrowInFrame, unexpected)) {
                assertSame(redPixels, frame.pixelIdentity());
                drawStaticIcon(bridge, target, frame, borrowInFrame);
                assertArrayEquals(new int[]{255, 0, 0, 255}, pixel(target, 8, 8));
            }
            try (var frame = atlas.prepare(tiles, 3L, "model-b", borrowInFrame, green)) {
                assertNotSame(redPixels, frame.pixelIdentity());
                drawStaticIcon(bridge, target, frame, borrowInFrame);
                assertArrayEquals(new int[]{0, 255, 0, 255}, pixel(target, 8, 8));
            }
            atlas.invalidate();
            try (var frame = atlas.prepare(tiles, 4L, "model-b", borrowInFrame, red)) {
                drawStaticIcon(bridge, target, frame, borrowInFrame);
                assertArrayEquals(new int[]{255, 0, 0, 255}, pixel(target, 8, 8));
            }
        }
    }

    private static void drawStaticIcon(SkijaRenderBridge bridge, FramebufferTarget target,
                                       ItemIconFrame icons, boolean borrowInFrame) {
        if (borrowInFrame) assertNull(icons.image);
        bridge.drawFrame(target, (canvas, frame) -> icons.paintInFrame(frame, () ->
                icons.icon("diamond").paint(canvas, new Rect(0, 0, 16, 16), 1)));
        if (borrowInFrame) assertNull(icons.image);
    }
    @Test void nestedSkijaPrepareIsRejectedAndEmptyStackIsTransparent(){
        var target=framebuffer(16,16);try(var runtime=AtomLibRuntime.open("item-empty");var bridge=new SkijaRenderBridge(runtime);var atlas=new ItemIconAtlas(bridge)){
            assertThrows(IllegalStateException.class,()->bridge.draw(target,c->atlas.prepare(List.of(),1,(t,w,h)->{})));
            try(var f=atlas.prepare(List.of(new ItemIconAtlas.Entry("empty",16,true)),1,(t,w,h)->fail("empty draws no native pass"))){bridge.draw(target,c->{c.clear(0xff00ff00);f.icon("empty").paint(c,new Rect(0,0,16,16),1);});assertArrayEquals(new int[]{0,255,0,255},pixel(target,8,8));}
        }
    }

    @Test void recordsPureGlColdAndWarmCostsWithoutClaimingMinecraftPerformance()throws Exception{
        try(var runtime=AtomLibRuntime.open("item-timing");var bridge=new SkijaRenderBridge(runtime);var atlas=new ItemIconAtlas(bridge)){
            var entries=new ArrayList<ItemIconAtlas.Entry>();for(int i=0;i<16;i++)entries.add(new ItemIconAtlas.Entry("pattern/"+i,32,false));
            var cpu=new ArrayList<Long>();var gpu=new ArrayList<Long>();int query=glGenQueries();long cold;
            try{
                for(int i=0;i<33;i++){long start=System.nanoTime();try(var frame=atlas.prepare(entries,i+1,(tiles,w,h)->{glBeginQuery(GL_TIME_ELAPSED,query);try{pattern(tiles,w,h);}finally{glEndQuery(GL_TIME_ELAPSED);}})){}long elapsed=System.nanoTime()-start;long nanos=glGetQueryObjectui64(query,GL_QUERY_RESULT);cpu.add(elapsed);gpu.add(nanos);}
                cold=cpu.get(0);var warm=new ArrayList<>(cpu.subList(1,cpu.size()));Collections.sort(warm);
                var dir=java.nio.file.Path.of(System.getProperty("atomlib.itemIconEvidence"));Files.createDirectories(dir);
                Files.writeString(dir.resolve("pure-gl-timing.json"),"{\"scope\":\"16 synthetic GL patterns; NOT Minecraft item rendering\",\"renderer\":\""+glGetString(GL_RENDERER)+"\",\"vendor\":\""+glGetString(GL_VENDOR)+"\",\"version\":\""+glGetString(GL_VERSION)+"\",\"warmSamples\":32,\"coldCpuNanos\":"+cold+",\"warmCpuMedianNanos\":"+warm.get(16)+",\"warmCpuP95Nanos\":"+warm.get(30)+",\"cpuPrepareAndCloseNanos\":"+cpu+",\"gpuClearPatternOnlyNanos\":"+gpu+",\"allocations\":"+atlas.allocationCount()+",\"minecraftRun\":false}");
            }finally{glDeleteQueries(query);}
        }
    }

    @Test void depthIsOwnedAndHandlesRejectWrongThreadsAndContexts()throws Exception{
        var host=framebuffer(16,16);glBindFramebuffer(GL_FRAMEBUFFER,host.framebuffer());glDepthMask(true);glClearDepth(.25);glClear(GL_DEPTH_BUFFER_BIT);
        try(var runtime=AtomLibRuntime.open("item-context");var bridge=new SkijaRenderBridge(runtime);var atlas=new ItemIconAtlas(bridge)){
            try(var frame=atlas.prepare(List.of(new ItemIconAtlas.Entry("a",16,false)),1,ItemIconHiddenGlTest::pattern)){
                glBindFramebuffer(GL_READ_FRAMEBUFFER,host.framebuffer());var value=org.lwjgl.BufferUtils.createFloatBuffer(1);glReadPixels(8,8,1,1,GL_DEPTH_COMPONENT,GL_FLOAT,value);assertEquals(.25f,value.get(0),.0001f,"host depth preserved");
                glBindFramebuffer(GL_READ_FRAMEBUFFER,atlas.framebufferId());glReadPixels(8,8,1,1,GL_DEPTH_COMPONENT,GL_FLOAT,value);assertEquals(1,value.get(0),.0001f,"owned depth cleared");
                glBindFramebuffer(GL_READ_FRAMEBUFFER,host.framebuffer());
                var failure=new java.util.concurrent.atomic.AtomicReference<Throwable>();var icon=frame.icon("a");var thread=new Thread(()->{try{icon.paint(null,new Rect(0,0,1,1),1);}catch(Throwable e){failure.set(e);}});thread.start();thread.join();assertInstanceOf(IllegalStateException.class,failure.get());
                long original=org.lwjgl.glfw.GLFW.glfwGetCurrentContext();var caps=org.lwjgl.opengl.GL.getCapabilities();long other=org.lwjgl.glfw.GLFW.glfwCreateWindow(16,16,"item context rejection",0,0);assertNotEquals(0,other);
                try{org.lwjgl.glfw.GLFW.glfwMakeContextCurrent(other);org.lwjgl.opengl.GL.createCapabilities();assertThrows(IllegalStateException.class,()->icon.paint(null,new Rect(0,0,1,1),1));}
                finally{org.lwjgl.glfw.GLFW.glfwMakeContextCurrent(original);org.lwjgl.opengl.GL.setCapabilities(caps);org.lwjgl.glfw.GLFW.glfwDestroyWindow(other);}
            }
        }
    }
}
