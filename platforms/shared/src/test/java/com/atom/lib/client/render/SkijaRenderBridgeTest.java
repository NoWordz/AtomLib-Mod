// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.AtomLibRuntime;
import com.atom.lib.RuntimeHandle;
import com.atom.lib.image.ImageDownsampler;
import io.github.humbleui.skija.BackendTexture;
import io.github.humbleui.skija.ColorAlphaType;
import io.github.humbleui.skija.ColorType;
import io.github.humbleui.skija.GLTextureInfo;
import io.github.humbleui.skija.Paint;
import io.github.humbleui.skija.Bitmap;
import io.github.humbleui.skija.Image;
import io.github.humbleui.skija.SurfaceOrigin;
import io.github.humbleui.types.Rect;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;
import org.junit.jupiter.api.condition.EnabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.lwjgl.glfw.GLFW;
import org.lwjgl.opengl.GL;
import org.lwjgl.system.SharedLibrary;
import java.util.HashMap;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.opengl.GL33C.*;

final class SkijaRenderBridgeTest extends HiddenGlFixture {
    @Test
    @EnabledOnOs(OS.WINDOWS)
    void unsupportedMinecraftInterfaceFallsBackOnCurrentFramebuffer() {
        var target = framebuffer(16, 16);
        var provider = GL.getFunctionProvider();
        var calls = new AtomicInteger();
        try (var runtime = AtomLibRuntime.open("gl-rejected-interface");
             var bridge = new SkijaRenderBridge(runtime, name -> {
                 calls.incrementAndGet();
                 // Keep the identity checks valid, but omit a required drawing function.
                 return name.equals("glDrawArrays") ? 0 : provider.getFunctionAddress(name);
             })) {
            bridge.draw(target, canvas -> canvas.clear(0xff123456));
            assertTrue(calls.get() > 2);
            assertArrayEquals(new int[]{18, 52, 86, 255}, pixel(target, 8, 8));
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"glGetString", "glBindFramebuffer", "callback exception"})
    @EnabledIf("com.atom.lib.client.render.SkijaGlEntrypoints#enabled")
    void explicitResolverFailureRestoresStateAndReleasesOwnershipForRetry(String failureKind) {
        var target = framebuffer(16, 16);
        int hostProgram = program();
        int hostVao = vao();
        int hostUnpack = buffer();
        glUseProgram(hostProgram);
        glBindVertexArray(hostVao);
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER, hostUnpack);
        glPixelStorei(GL_UNPACK_ROW_LENGTH, 37);
        glEnable(GL_BLEND);
        glViewport(3, 4, 18, 20);
        var capabilities = GL.getCapabilities();
        var provider = GL.getFunctionProvider();
        var resolverException = new IllegalStateException("Failure from the Java resolver");
        try (var runtime = AtomLibRuntime.open("gl-explicit-resolver");
             var failedBridge = new SkijaRenderBridge(runtime, name -> {
                 if (failureKind.equals("callback exception") && name.equals("glBindFramebuffer")) throw resolverException;
                 return name.equals(failureKind) ? 0 : provider.getFunctionAddress(name);
             })) {
            var failure = assertThrows(IllegalStateException.class, () ->
                    failedBridge.draw(target, canvas -> fail("A rejected context must never paint")));
            if (failureKind.equals("callback exception")) {
                assertSame(resolverException, failure);
            } else {
                assertTrue(failure.getMessage().contains(failureKind), failure::toString);
            }
            assertEquals(target.framebuffer(), glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(target.colorTexture(), glGetInteger(GL_TEXTURE_BINDING_2D));
            assertEquals(hostProgram, glGetInteger(GL_CURRENT_PROGRAM));
            assertEquals(hostVao, glGetInteger(GL_VERTEX_ARRAY_BINDING));
            assertEquals(hostUnpack, glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING));
            assertEquals(37, glGetInteger(GL_UNPACK_ROW_LENGTH));
            assertTrue(glIsEnabled(GL_BLEND));
            int[] viewport = new int[4];
            glGetIntegerv(GL_VIEWPORT, viewport);
            assertArrayEquals(new int[]{3, 4, 18, 20}, viewport);

            var resolved = new HashMap<String, Long>();
            Thread renderThread = Thread.currentThread();
            try (var bridge = new SkijaRenderBridge(runtime, name -> {
                assertSame(renderThread, Thread.currentThread());
                assertSame(capabilities, GL.getCapabilities());
                long address = provider.getFunctionAddress(name);
                resolved.put(name, address);
                return address;
            })) {
                bridge.draw(target, canvas -> canvas.clear(0xff12a4e6));
                assertEquals(capabilities.glGetString, resolved.get("glGetString"));
                assertEquals(capabilities.glBindFramebuffer, resolved.get("glBindFramebuffer"));
                assertTrue(resolved.keySet().stream().noneMatch(name -> name.startsWith("egl")));
                resolved.clear();
                bridge.draw(target, canvas -> canvas.clear(0xff123456));
                assertTrue(resolved.isEmpty(), "Drawing after creation must not call the resolver");
                assertArrayEquals(new int[]{18, 52, 86, 255}, pixel(target, 8, 8));
            }
        }
    }

    @Test
    @EnabledOnOs(OS.WINDOWS)
    @EnabledIf("com.atom.lib.client.render.SkijaGlEntrypoints#enabled")
    void nativeWindowsResolverRejectsAnAddressOutsideTheCurrentCapabilities() {
        var provider = (SharedLibrary) GL.getFunctionProvider();
        var caps = GL.getCapabilities();
        var target = framebuffer(16, 16);
        try (var runtime = AtomLibRuntime.open("wgl-address-mismatch")) {
            var failure = assertThrows(IllegalStateException.class, () ->
                    SkijaGlEntrypoints.makeWindowsContext(provider.address(), caps.glGetString,
                            caps.glBindFramebuffer + 1));
            assertTrue(failure.getMessage().contains("glBindFramebuffer"), failure::toString);
            try (var bridge = new SkijaRenderBridge(runtime)) {
                bridge.draw(target, canvas -> canvas.clear(0xff123456));
                assertArrayEquals(new int[]{18, 52, 86, 255}, pixel(target, 8, 8));
            }
        }
    }

    @Test
    @EnabledIf("com.atom.lib.client.render.SkijaGlEntrypoints#enabled")
    void explicitBridgeRebindsAfterClosingThePreviousContextOwner() {
        long originalWindow = GlContext.current();
        var originalCapabilities = GL.getCapabilities();
        try (var runtime = AtomLibRuntime.open("gl-context-recreation")) {
            io.github.humbleui.skija.DirectContext original;
            try (var bridge = new SkijaRenderBridge(runtime)) {
                original = bridge.withContext(context -> context);
            }
            assertTrue(original.isClosed());

            long replacement = GLFW.glfwCreateWindow(32, 32, "Replacement hidden GL context", 0, 0);
            assertNotEquals(0, replacement);
            assertNotEquals(originalWindow, replacement);
            try {
                GLFW.glfwMakeContextCurrent(replacement);
                GL.createCapabilities();
                assertNotSame(originalCapabilities, GL.getCapabilities());
                try (var bridge = new SkijaRenderBridge(runtime)) {
                    bridge.withContext(context -> {
                        assertFalse(context.isClosed());
                        assertNotSame(original, context);
                        return null;
                    });
                }
            } finally {
                GLFW.glfwMakeContextCurrent(originalWindow);
                GL.setCapabilities(originalCapabilities);
                GLFW.glfwDestroyWindow(replacement);
            }
        }
    }

    @Test void gpuSnapshotBypassesCpuDownsamplingAndRemainsDrawable() {
        var source=framebuffer(64,64);var target=framebuffer(16,16);
        try(var runtime=AtomLibRuntime.open("gpu-image-fallback");var bridge=new SkijaRenderBridge(runtime);var cache=new ImageDownsampler(4096,4,2)) {
            bridge.draw(source,c->c.clear(0xff12a4e6));
            try(var image=bridge.captureFrame(source)) {
                assertNull(image.peekPixels(),"GPU fixture must not expose CPU pixels");
                assertSame(image,cache.select(image,8,8,false));assertEquals(0,cache.size());
                bridge.draw(target,c->c.drawImageRect(image,Rect.makeXYWH(0,0,16,16)));
                assertArrayEquals(new int[]{18,164,230,255},pixel(target,8,8));assertFalse(image.isClosed());
            }
        }
        assertEquals(GL_NO_ERROR,glGetError());
    }
    @Test void borrowedFrameSharesOneContextAndExpiresAfterCallbackWithoutTransferringOwnership() {
        FramebufferTarget target=framebuffer(16,16);
        try(RuntimeHandle runtime=AtomLibRuntime.open("gl-borrow");SkijaRenderBridge bridge=new SkijaRenderBridge(runtime)) {
            bridge.prepare(target);
            var leasedContext=bridge.withContext(context -> context);
            assertNotNull(leasedContext);
            var firstContext=bridge.withFrameAccess(target,frame -> frame.context());
            assertSame(leasedContext,firstContext);
            BorrowedFrame[] escaped=new BorrowedFrame[1];boolean[] painted={false};
            bridge.drawFrame(target,(canvas,frame) -> {
                painted[0]=true;escaped[0]=frame;
                assertSame(firstContext,frame.context());assertNotNull(frame.backendRenderTarget());
                assertSame(canvas,frame.surface().getCanvas());
                assertThrows(IllegalStateException.class,() -> bridge.prepare(target));
                assertThrows(IllegalStateException.class,() -> bridge.withFrameAccess(target,f -> null));
                assertThrows(IllegalStateException.class,() -> bridge.withContext(context -> context));
                assertThrows(IllegalStateException.class,bridge::invalidate);
                CompletableFuture.runAsync(() -> assertThrows(IllegalStateException.class,frame::context)).join();
                canvas.clear(0xff123456);
            });
            assertTrue(painted[0]);
            assertThrows(IllegalStateException.class,escaped[0]::context);
            assertThrows(IllegalStateException.class,escaped[0]::backendRenderTarget);
            assertThrows(IllegalStateException.class,escaped[0]::surface);
            assertFalse(firstContext.isClosed());
            assertArrayEquals(new int[]{18,52,86,255},pixel(target,4,4));
        }
    }

    @Test void detachedRecordingUsesTheLiveTargetWithoutDrawingIntoIt() {
        var fallback = framebuffer(16, 16);
        var layer = framebuffer(24, 24);
        try (var runtime = AtomLibRuntime.open("record-detached"); var bridge = new SkijaRenderBridge(runtime)) {
            bridge.draw(fallback, canvas -> canvas.clear(0xff102030));
            bridge.draw(layer, canvas -> canvas.clear(0xff406080));
            bridge.recordFrame(fallback, (canvas, frame) -> {
                assertEquals(24, frame.surface().getWidth());
                try (var recorder = new io.github.humbleui.skija.PictureRecorder()) {
                    recorder.beginRecording(Rect.makeWH(16, 16)).clear(0xff8899aa);
                    try (var picture = recorder.finishRecordingAsPicture()) {
                        assertTrue(picture.getApproximateOpCount() > 0);
                    }
                }
            });
            assertArrayEquals(new int[]{64, 96, 128, 255}, pixel(layer, 4, 4));
            assertArrayEquals(new int[]{16, 32, 48, 255}, pixel(fallback, 4, 4));
            bridge.invalidate();
            bridge.recordFrame(fallback, (canvas, frame) -> assertEquals(16, frame.surface().getWidth()));
        }
    }

    @Test void captureReturnsAnOwnedImageAndFrameAccessExceptionsExpireTheBorrow() {
        FramebufferTarget target=framebuffer(16,16);
        try(RuntimeHandle runtime=AtomLibRuntime.open("gl-capture");SkijaRenderBridge bridge=new SkijaRenderBridge(runtime)) {
            bridge.draw(target,c -> c.clear(0xff102030));
            Image snapshot=bridge.captureFrame(target);
            assertNotNull(snapshot);
            try(snapshot) {
                BorrowedFrame[] escaped=new BorrowedFrame[1];
                assertThrows(IllegalArgumentException.class,() -> bridge.withFrameAccess(target,frame -> {
                    escaped[0]=frame;throw new IllegalArgumentException("borrow callback failed");
                }));
                assertThrows(IllegalStateException.class,escaped[0]::surface);
                bridge.draw(target,c -> { c.clear(0xff000000);c.drawImage(snapshot,0,0); });
                assertArrayEquals(new int[]{16,32,48,255},pixel(target,4,4));
            }
            bridge.draw(target,c -> c.clear(0xff405060));
            assertArrayEquals(new int[]{64,80,96,255},pixel(target,4,4));
        }
        assertEquals(GL_NO_ERROR,glGetError());
    }

    @Test void realImageUploadIsProtectedFromHostPboAndPixelStoreSettings() {
        FramebufferTarget target=framebuffer(16,16);
        int pack=buffer(),unpack=buffer();
        try(RuntimeHandle runtime=AtomLibRuntime.open("gl-upload");Bitmap bitmap=new Bitmap();SkijaRenderBridge bridge=new SkijaRenderBridge(runtime)) {
            assertTrue(bitmap.allocN32Pixels(2,2));bitmap.erase(0xffff0000);
            try(Image image=Image.makeRasterFromBitmap(bitmap)) {
                glBindBuffer(GL_PIXEL_PACK_BUFFER,pack);glBufferData(GL_PIXEL_PACK_BUFFER,4096,GL_STREAM_READ);
                glBindBuffer(GL_PIXEL_UNPACK_BUFFER,unpack);glBufferData(GL_PIXEL_UNPACK_BUFFER,4096,GL_STREAM_DRAW);
                glPixelStorei(GL_PACK_ROW_LENGTH,31);glPixelStorei(GL_UNPACK_ROW_LENGTH,37);
                glPixelStorei(GL_UNPACK_SKIP_ROWS,5);glPixelStorei(GL_UNPACK_ALIGNMENT,8);
                bridge.draw(target,c -> c.drawImageRect(image,Rect.makeXYWH(0,0,16,16)));
                assertEquals(pack,glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING));assertEquals(unpack,glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING));
                assertEquals(31,glGetInteger(GL_PACK_ROW_LENGTH));assertEquals(37,glGetInteger(GL_UNPACK_ROW_LENGTH));
                assertEquals(5,glGetInteger(GL_UNPACK_SKIP_ROWS));assertEquals(8,glGetInteger(GL_UNPACK_ALIGNMENT));
                assertArrayEquals(new int[]{255,0,0,255},pixel(target,8,8));
            }
        }
        assertTrue(glIsFramebuffer(target.framebuffer()));assertTrue(glIsTexture(target.colorTexture()));
        assertEquals(GL_NO_ERROR,glGetError());
    }

    /**
     * The consumer shape AC uses for item icons: render into a host FBO outside
     * any Skija pass with dirty PACK/UNPACK/PBO state, then import the finished
     * texture inside one borrowed context callback. The borrowed phase must
     * normalize pixel transfer and restore exactly what the host left behind.
     */
    @Test void hostOffscreenTextureImportsInsideTheBorrowAfterAPollutedVanillaPass() {
        FramebufferTarget target=framebuffer(16,16);
        FramebufferTarget icon=framebuffer(16,16);
        int pack=buffer(),unpack=buffer();
        try(RuntimeHandle runtime=AtomLibRuntime.open("gl-host-import");SkijaRenderBridge bridge=new SkijaRenderBridge(runtime)) {
            bridge.prepare(target);
            glBindBuffer(GL_PIXEL_PACK_BUFFER,pack);glBufferData(GL_PIXEL_PACK_BUFFER,4096,GL_STREAM_READ);
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER,unpack);glBufferData(GL_PIXEL_UNPACK_BUFFER,4096,GL_STREAM_DRAW);
            glPixelStorei(GL_UNPACK_ROW_LENGTH,37);glPixelStorei(GL_UNPACK_SKIP_ROWS,5);glPixelStorei(GL_UNPACK_ALIGNMENT,8);
            bridge.vanillaPass(() -> {
                glBindFramebuffer(GL_FRAMEBUFFER,icon.framebuffer());
                glViewport(0,0,16,16);glDisable(GL_SCISSOR_TEST);glColorMask(true,true,true,true);
                glClearColor(1f,0f,0f,1f);glClear(GL_COLOR_BUFFER_BIT);
            });
            Image imported=bridge.withContext(context -> {
                assertEquals(0,glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING),"the borrow normalizes PACK PBO");
                assertEquals(0,glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING),"the borrow normalizes UNPACK PBO");
                assertEquals(0,glGetInteger(GL_UNPACK_ROW_LENGTH));
                try(BackendTexture backend=BackendTexture.makeGL(16,16,false,
                        new GLTextureInfo(GL_TEXTURE_2D,icon.colorTexture(),GL_RGBA8))) {
                    return Image.borrowTextureFrom(context,backend,SurfaceOrigin.BOTTOM_LEFT,
                            ColorType.RGBA_8888,ColorAlphaType.PREMUL,null,() -> {});
                }
            });
            // Checked before any readback helper, which binds its own PACK PBO.
            assertEquals(pack,glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING));
            assertEquals(unpack,glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING));
            assertEquals(37,glGetInteger(GL_UNPACK_ROW_LENGTH));
            assertEquals(5,glGetInteger(GL_UNPACK_SKIP_ROWS));
            assertEquals(8,glGetInteger(GL_UNPACK_ALIGNMENT));
            try(imported) {
                bridge.draw(target,c -> c.drawImageRect(imported,Rect.makeXYWH(0,0,16,16)));
                assertArrayEquals(new int[]{255,0,0,255},pixel(target,8,8));
            }
            bridge.draw(target,c -> c.clear(0xff00ff00));
            assertArrayEquals(new int[]{0,255,0,255},pixel(target,6,6));
        }
        assertEquals(GL_NO_ERROR,glGetError());
    }

    @Test void aFailedBorrowImportExpiresAndRestoresTheHostPixelState() {
        FramebufferTarget target=framebuffer(16,16);
        int unpack=buffer();
        try(RuntimeHandle runtime=AtomLibRuntime.open("gl-host-import-failure");SkijaRenderBridge bridge=new SkijaRenderBridge(runtime)) {
            bridge.prepare(target);
            glBindBuffer(GL_PIXEL_UNPACK_BUFFER,unpack);glBufferData(GL_PIXEL_UNPACK_BUFFER,4096,GL_STREAM_DRAW);
            glPixelStorei(GL_UNPACK_ALIGNMENT,8);
            assertThrows(IllegalStateException.class,() -> bridge.withContext(context -> {
                assertEquals(1,glGetInteger(GL_UNPACK_ALIGNMENT),"the borrow normalizes UNPACK alignment");
                throw new IllegalStateException("import failed");
            }));
            assertEquals(unpack,glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING));
            assertEquals(8,glGetInteger(GL_UNPACK_ALIGNMENT));
            bridge.draw(target,c -> c.clear(0xff0000ff));
            assertArrayEquals(new int[]{0,0,255,255},pixel(target,4,4));
        }
        assertEquals(GL_NO_ERROR,glGetError());
    }

    @Test void textureResourcesUseTheSkiaScopeForBothLeasesAroundVanillaDrawing() {
        FramebufferTarget target=framebuffer(16,16),first=framebuffer(16,16),second=framebuffer(16,16);
        int pack=buffer(),unpack=buffer(),ubo=buffer();
        int scratch=Math.min(32,glGetInteger(GL_MAX_TEXTURE_IMAGE_UNITS))-1;
        int high=glGetInteger(GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS)-1;
        glActiveTexture(GL_TEXTURE0+scratch);
        int scratchTexture=texture(GL_TEXTURE_2D),scratchSampler=sampler();
        glBindSampler(scratch,scratchSampler);
        glActiveTexture(GL_TEXTURE0+high);
        int highCube=texture(GL_TEXTURE_CUBE_MAP);
        glBindBuffer(GL_UNIFORM_BUFFER,ubo);
        glBufferData(GL_UNIFORM_BUFFER,64,GL_STATIC_DRAW);
        glBindBufferBase(GL_UNIFORM_BUFFER,1,ubo);
        glEnable(GL_CLIP_DISTANCE0);
        glBindBuffer(GL_PIXEL_PACK_BUFFER,pack);
        glBufferData(GL_PIXEL_PACK_BUFFER,4096,GL_STREAM_READ);
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER,unpack);
        glBufferData(GL_PIXEL_UNPACK_BUFFER,4096,GL_STREAM_DRAW);
        int[] firstLeaseCalls=new int[2],secondLeaseCalls=new int[2],fullCalls=new int[2];
        AtomicInteger releases=new AtomicInteger();

        try(var runtime=AtomLibRuntime.open("gl-texture-resources");var bridge=new SkijaRenderBridge(runtime)) {
            Object owner=null;
            Image previous=null;
            try {
                for(int frame=0;frame<2;frame++) {
                    Image old=previous;
                    try(GlStateScope scope=GlStateScope.capture()) {}
                    fullCalls[frame]=GlStateScope.lastCaptureCalls();
                    Object currentOwner=bridge.withTextureResources(resources -> {
                        resources.flush();
                        if(old!=null) old.close();
                        return resources.ownerIdentity();
                    });
                    firstLeaseCalls[frame]=GlStateScope.lastCaptureCalls();
                    if(frame==0) owner=currentOwner;else assertSame(owner,currentOwner);
                    assertEquals(frame,releases.get(),"previous image released after submitting sampling");
                    previous=null;

                    FramebufferTarget icon=frame==0 ? first : second;
                    float red=frame==0 ? 1 : 0;
                    bridge.vanillaPass(() -> {
                        glBindFramebuffer(GL_DRAW_FRAMEBUFFER,icon.framebuffer());
                        glBindFramebuffer(GL_READ_FRAMEBUFFER,target.framebuffer());
                        glViewport(1,2,12,13);
                        glDisable(GL_SCISSOR_TEST);
                        glColorMask(true,true,true,true);
                        glClearColor(red,1-red,0,1);
                        glClear(GL_COLOR_BUFFER_BIT);
                        glPixelStorei(GL_PACK_ROW_LENGTH,31);
                        glPixelStorei(GL_UNPACK_ALIGNMENT,8);
                    });
                    previous=bridge.withTextureResources(resources -> {
                        assertEquals(0,glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING));
                        assertEquals(0,glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING));
                        assertEquals(0,glGetInteger(GL_PACK_ROW_LENGTH));
                        assertEquals(1,glGetInteger(GL_UNPACK_ALIGNMENT));
                        return resources.borrowRgba8Texture(16,16,icon.colorTexture(),releases::incrementAndGet);
                    });
                    secondLeaseCalls[frame]=GlStateScope.lastCaptureCalls();
                    assertEquals(icon.framebuffer(),glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING));
                    assertEquals(target.framebuffer(),glGetInteger(GL_READ_FRAMEBUFFER_BINDING));
                    assertArrayEquals(new int[]{1,2,12,13},GlStateScopeTest.ints(GL_VIEWPORT,4));
                    assertEquals(pack,glGetInteger(GL_PIXEL_PACK_BUFFER_BINDING));
                    assertEquals(unpack,glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING));
                    assertEquals(31,glGetInteger(GL_PACK_ROW_LENGTH));
                    assertEquals(8,glGetInteger(GL_UNPACK_ALIGNMENT));
                    assertTrue(glIsEnabled(GL_CLIP_DISTANCE0));
                    assertEquals(ubo,glGetIntegeri(GL_UNIFORM_BUFFER_BINDING,1));
                    assertEquals(GL_TEXTURE0+high,glGetInteger(GL_ACTIVE_TEXTURE));
                    assertEquals(highCube,glGetInteger(GL_TEXTURE_BINDING_CUBE_MAP));
                    glActiveTexture(GL_TEXTURE0+scratch);
                    assertEquals(scratchTexture,glGetInteger(GL_TEXTURE_BINDING_2D));
                    assertEquals(scratchSampler,glGetIntegeri(GL_SAMPLER_BINDING,scratch));
                    glActiveTexture(GL_TEXTURE0+high);

                    Image image=previous;
                    glDisable(GL_CLIP_DISTANCE0);
                    bridge.draw(target,c -> c.drawImage(image,0,0));
                    glEnable(GL_CLIP_DISTANCE0);
                    assertArrayEquals(frame==0 ? new int[]{255,0,0,255} : new int[]{0,255,0,255},pixel(target,8,8));
                    assertEquals(frame,releases.get(),"drawing retains the current texture");
                    // Readback uses its own PACK state. Put back the host's binding for the next lease.
                    glBindBuffer(GL_PIXEL_PACK_BUFFER,pack);
                }
                Image last=previous;
                bridge.withTextureResources(resources -> {
                    resources.flush();
                    last.close();
                    return null;
                });
            } finally {
                if(previous!=null && !previous.isClosed()) previous.close();
            }
        }
        assertEquals(2,releases.get());
        assertTrue(glIsTexture(first.colorTexture()));
        assertTrue(glIsTexture(second.colorTexture()));
        assertEquals(GL_NO_ERROR,glGetError());
        for(int i=0;i<2;i++) {
            assertTrue(firstLeaseCalls[i]<fullCalls[i],"flush lease used "+firstLeaseCalls[i]+" vs full "+fullCalls[i]);
            assertTrue(secondLeaseCalls[i]<fullCalls[i],"import lease used "+secondLeaseCalls[i]+" vs full "+fullCalls[i]);
        }
        System.out.println("Item resource GL entries: full="+java.util.Arrays.toString(fullCalls)
                +" flush="+java.util.Arrays.toString(firstLeaseCalls)+" import="+java.util.Arrays.toString(secondLeaseCalls));
    }

    @Test void textureResourceCallbackCannotEscapeTheRenderContextAndRestoresStateOnFailure() {
        FramebufferTarget target=framebuffer(16,16);
        int unpack=buffer();
        glBindBuffer(GL_PIXEL_UNPACK_BUFFER,unpack);
        glPixelStorei(GL_UNPACK_ALIGNMENT,8);
        SkijaRenderBridge.TextureResources[] escaped=new SkijaRenderBridge.TextureResources[1];
        try(var runtime=AtomLibRuntime.open("gl-texture-resources-failure");var bridge=new SkijaRenderBridge(runtime)) {
            IllegalArgumentException error=assertThrows(IllegalArgumentException.class,() -> bridge.withTextureResources(resources -> {
                escaped[0]=resources;
                assertThrows(IllegalStateException.class,() -> bridge.withContext(context -> null));
                assertThrows(IllegalStateException.class,() -> bridge.vanillaPass(() -> fail("must not run")));
                assertThrows(IllegalStateException.class,bridge::close);
                CompletableFuture.runAsync(() -> assertThrows(IllegalStateException.class,resources::ownerIdentity)).join();
                assertEquals(1,glGetInteger(GL_UNPACK_ALIGNMENT));
                throw new IllegalArgumentException("resource callback failed");
            }));
            assertEquals("resource callback failed",error.getMessage());
            assertEquals(unpack,glGetInteger(GL_PIXEL_UNPACK_BUFFER_BINDING));
            assertEquals(8,glGetInteger(GL_UNPACK_ALIGNMENT));
            assertThrows(IllegalStateException.class,escaped[0]::flush);
            assertThrows(IllegalStateException.class,escaped[0]::ownerIdentity);
            bridge.draw(target,c -> c.clear(0xff102030));
            assertArrayEquals(new int[]{16,32,48,255},pixel(target,8,8));
        }
        assertEquals(GL_NO_ERROR,glGetError());
    }

    @Test void noStencilFramebufferWorksAndInvalidAttachmentDoesNotPoisonTheNextPass() {
        FramebufferTarget target=framebuffer(16,16);
        glFramebufferRenderbuffer(GL_FRAMEBUFFER,GL_DEPTH_STENCIL_ATTACHMENT,GL_RENDERBUFFER,0);
        assertEquals(GL_FRAMEBUFFER_COMPLETE,glCheckFramebufferStatus(GL_FRAMEBUFFER));
        try(RuntimeHandle runtime=AtomLibRuntime.open("gl-no-stencil");SkijaRenderBridge bridge=new SkijaRenderBridge(runtime)) {
            FramebufferTarget bad=new FramebufferTarget(target.identity(),target.framebuffer(),target.colorTexture(),17,16);
            assertThrows(IllegalArgumentException.class,() -> bridge.draw(bad,c -> {}));
            bridge.draw(target,c -> c.clear(0xff112233));
            assertArrayEquals(new int[]{17,34,51,255},pixel(target,10,10));
            bridge.invalidate();bridge.draw(target,c -> c.clear(0xff445566));
            assertArrayEquals(new int[]{68,85,102,255},pixel(target,10,10));
        }
        assertEquals(GL_NO_ERROR,glGetError());
    }

    @Test void skijaVanillaSkijaPaintsRealPixelsAndRebuildsForSameSizeNewFboAndResize() {
        FramebufferTarget first=framebuffer(32,32),second=framebuffer(32,32),large=framebuffer(48,24);
        try(RuntimeHandle runtime=AtomLibRuntime.open("gl-roundtrip");SkijaRenderBridge bridge=new SkijaRenderBridge(runtime)) {
            bridge.draw(first,c -> c.clear(0xffff0000));
            assertArrayEquals(new int[]{255,0,0,255},pixel(first,4,4));
            bridge.vanillaPass(() -> {
                glBindFramebuffer(GL_FRAMEBUFFER,first.framebuffer());glDisable(GL_SCISSOR_TEST);glColorMask(true,true,true,true);
                glClearColor(0,1,0,1);glClear(GL_COLOR_BUFFER_BIT);
            });
            bridge.draw(first,c -> { try(Paint p=new Paint().setColor(0xff0000ff)) { c.drawRect(Rect.makeXYWH(0,0,8,8),p); } });
            assertArrayEquals(new int[]{0,0,255,255},pixel(first,4,27));
            assertArrayEquals(new int[]{0,255,0,255},pixel(first,20,20));
            bridge.draw(second,c -> c.clear(0xffffff00));
            assertArrayEquals(new int[]{255,255,0,255},pixel(second,4,4));
            assertArrayEquals(new int[]{0,255,0,255},pixel(first,20,20));
            bridge.draw(large,c -> c.clear(0xffff00ff));
            assertArrayEquals(new int[]{255,0,255,255},pixel(large,47,23));
        }
        assertEquals(GL_NO_ERROR,glGetError());
    }

    @Test void exceptionRestoresStateAndRejectsNestedDrawVanillaAndCloseInsidePass() {
        FramebufferTarget target=framebuffer(32,32);
        int vao=vao(),buffer=buffer();
        glBindVertexArray(vao);glBindBuffer(GL_ARRAY_BUFFER,buffer);glViewport(2,3,19,20);
        glEnable(GL_SCISSOR_TEST);glScissor(1,2,3,4);
        try(RuntimeHandle runtime=AtomLibRuntime.open("gl-failure");SkijaRenderBridge bridge=new SkijaRenderBridge(runtime)) {
            IllegalArgumentException failure=assertThrows(IllegalArgumentException.class,() -> bridge.draw(target,c -> {
                assertThrows(IllegalStateException.class,() -> bridge.draw(target,nested -> nested.clear(0xffffffff)));
                assertThrows(IllegalStateException.class,() -> bridge.vanillaPass(() -> fail("must not run")));
                assertThrows(IllegalStateException.class,bridge::close);
                c.save();c.translate(100,100);
                throw new IllegalArgumentException("callback failure");
            }));
            assertEquals("callback failure",failure.getMessage());
            assertArrayEquals(new int[]{2,3,19,20},GlStateScopeTest.ints(GL_VIEWPORT,4));
            assertTrue(glIsEnabled(GL_SCISSOR_TEST));assertEquals(vao,glGetInteger(GL_VERTEX_ARRAY_BINDING));assertEquals(buffer,glGetInteger(GL_ARRAY_BUFFER_BINDING));
            bridge.draw(target,c -> c.clear(0xff00ffff));
            assertArrayEquals(new int[]{0,255,255,255},pixel(target,4,4));
        }
        assertEquals(GL_NO_ERROR,glGetError());
    }

    @Test void bridgeHasOneContextOwnerRejectsWrongThreadAndClosesExplicitly() {
        FramebufferTarget target=framebuffer(16,16);
        try(RuntimeHandle runtime=AtomLibRuntime.open("gl-owner")) {
            SkijaRenderBridge first=new SkijaRenderBridge(runtime),second=new SkijaRenderBridge(runtime);
            try {
                first.draw(target,c -> c.clear(0xff112233));
                assertThrows(IllegalStateException.class,() -> second.draw(target,c -> {}));
                CompletableFuture.runAsync(() -> assertThrows(IllegalStateException.class,() -> first.draw(target,c -> {}))).join();
                first.close();first.close();
                assertThrows(IllegalStateException.class,() -> first.draw(target,c -> {}));
                second.draw(target,c -> c.clear(0xff334455));
                assertArrayEquals(new int[]{51,68,85,255},pixel(target,2,2));
            } finally { second.close();first.close(); }
        }
    }
}
