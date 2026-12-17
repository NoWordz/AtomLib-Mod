// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render.backdrop;

import com.atom.lib.client.render.HiddenGlFixture;
import com.atom.lib.geometry.Rect;
import jdk.jfr.Recording;
import jdk.jfr.consumer.RecordingFile;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.opengl.GL33C.*;

final class BackdropPerformanceTest extends HiddenGlFixture {
    @Test void onlyTheSameCaptureAndRadiusCanReuseFilteredPixels() throws Exception {
        var source=framebuffer(33,23);
        var destination=framebuffer(33,23);
        var all=new Rect(0,0,33,23);
        var style=new BackdropStyle(4,0,1,0);
        try(var renderer=new BackdropRenderer()) {
            var ticket=renderer.capture(source,all,1);
            var count=BackdropRenderer.class.getDeclaredField("filterPasses");
            count.setAccessible(true);
            assertTrue(renderer.draw(ticket,destination,new Rect(1,1,12,12),style).drawn());
            assertTrue(renderer.draw(ticket,destination,new Rect(9,2,12,12),style).drawn());
            assertEquals(4,count.getLong(renderer));
            assertTrue(renderer.draw(ticket,destination,all,new BackdropStyle(6,0,1,0)).drawn());
            assertEquals(8,count.getLong(renderer));
            var next=renderer.capture(source,all,1);
            assertThrows(IllegalStateException.class, () -> renderer.draw(ticket,destination,all,style));
            assertTrue(renderer.draw(next,destination,all,style).drawn());
            assertEquals(12,count.getLong(renderer));
        }
    }

    @Test void resizeKeepsObjectNamesWhileStorageHasExactRequestedDimensions() {
        try(var buffers=new BackdropBuffers()) {
            buffers.ensure(32,24);int[] textures=buffers.textures.clone(),fbos=buffers.fbos.clone();
            // Deleted object names may immediately be recycled by the driver.
            // A non-sampling texture parameter distinguishes reuse from delete/gen.
            for(int texture:textures){glBindTexture(GL_TEXTURE_2D,texture);glTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_COMPARE_FUNC,GL_GREATER);}
            for(int[] size:new int[][]{{48,35},{19,13},{32,24}}) {
                buffers.ensure(size[0],size[1]);
                assertArrayEquals(textures,buffers.textures,"Resize must reuse owned texture objects");
                assertArrayEquals(fbos,buffers.fbos,"Resize must reuse owned framebuffer objects");
                for(int texture:buffers.textures) {
                    glBindTexture(GL_TEXTURE_2D,texture);
                    assertEquals(GL_GREATER,glGetTexParameteri(GL_TEXTURE_2D,GL_TEXTURE_COMPARE_FUNC),"The original object survives resize");
                    assertEquals(size[0],glGetTexLevelParameteri(GL_TEXTURE_2D,0,GL_TEXTURE_WIDTH));
                    assertEquals(size[1],glGetTexLevelParameteri(GL_TEXTURE_2D,0,GL_TEXTURE_HEIGHT));
                }
            }
        }
    }

    @Test void sameTargetConvenienceRenderValidatesOnceButPublicDrawAlwaysRevalidates() throws Exception {
        var target=framebuffer(48,48);var region=new Rect(8,8,32,32);var style=new BackdropStyle(4,3,1,0);
        var count=BackdropRenderer.class.getDeclaredField("validations");count.setAccessible(true);
        try(var renderer=new BackdropRenderer()) {
            assertTrue(renderer.render(target,target,region,style,1).drawn());
            assertEquals(1,count.getLong(renderer));
            var snapshot=renderer.capture(target,region,2);
            renderer.draw(snapshot,target,region,style);assertEquals(3,count.getLong(renderer));
            glBindFramebuffer(GL_FRAMEBUFFER,target.framebuffer());
            glFramebufferTexture2D(GL_FRAMEBUFFER,GL_COLOR_ATTACHMENT0,GL_TEXTURE_2D,0,0);
            assertFalse(renderer.draw(snapshot,target,region,style).drawn(),"Public calls must detect external attachment mutation");
            assertEquals(4,count.getLong(renderer));
            assertEquals(GL_NO_ERROR,glGetError());
        }
    }

    @Test void blurOnlySnapshotsItsTextureUnitAndPreservesSeparateHostBindings(@TempDir Path directory) throws Exception {
        var source = framebuffer(48, 48);
        var destination = framebuffer(48, 48);
        var output = new Rect(8, 8, 32, 32);
        var style = new BackdropStyle(4, 3, 1, 0);
        int high = glGetInteger(GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS) - 1;
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, source.colorTexture());
        glActiveTexture(GL_TEXTURE0 + high);
        glBindTexture(GL_TEXTURE_2D, destination.colorTexture());
        glBindFramebuffer(GL_READ_FRAMEBUFFER, source.framebuffer());
        glReadBuffer(GL_NONE);
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, destination.framebuffer());
        glDrawBuffer(GL_NONE);
        Path record = directory.resolve("blur.jfr");
        try (var renderer = new BackdropRenderer(); var recording = new Recording()) {
            recording.enable("com.atomlib.GlStateCapture");
            recording.start();
            assertTrue(renderer.render(source, destination, output, style, 1).drawn());
            recording.stop();
            recording.dump(record);
            assertEquals(source.framebuffer(), glGetInteger(GL_READ_FRAMEBUFFER_BINDING));
            assertEquals(destination.framebuffer(), glGetInteger(GL_DRAW_FRAMEBUFFER_BINDING));
            assertEquals(GL_NONE, glGetInteger(GL_READ_BUFFER));
            assertEquals(GL_NONE, glGetInteger(GL_DRAW_BUFFER0));
            assertEquals(GL_TEXTURE0 + high, glGetInteger(GL_ACTIVE_TEXTURE));
            assertEquals(destination.colorTexture(), glGetInteger(GL_TEXTURE_BINDING_2D));
            glActiveTexture(GL_TEXTURE0);
            assertEquals(source.colorTexture(), glGetInteger(GL_TEXTURE_BINDING_2D));
            assertEquals(GL_NO_ERROR, glGetError());
        }
        var events = RecordingFile.readAllEvents(record).stream()
                .filter(event -> event.getEventType().getName().equals("com.atomlib.GlStateCapture")).toList();
        assertEquals(2, events.size());
        for (var event : events) {
            assertEquals(1, event.getInt("textureUnits"));
            assertEquals(1, event.getInt("textureTargets"));
        }
    }

    @Test void backdropPreservesIndexedHostViewportsAndScissors() {
        var caps = org.lwjgl.opengl.GL.getCapabilities();
        org.junit.jupiter.api.Assumptions.assumeTrue(caps.OpenGL41 || caps.GL_ARB_viewport_array);
        var target = framebuffer(48, 48);
        org.lwjgl.opengl.GL41C.glViewportIndexedf(0, 1.5f, 2, 31, 32);
        org.lwjgl.opengl.GL41C.glViewportIndexedf(1, 4, 5, 16, 17);
        org.lwjgl.opengl.GL41C.glScissorIndexed(0, 1, 3, 15, 18);
        org.lwjgl.opengl.GL41C.glScissorIndexed(1, 2, 4, 14, 17);
        glEnablei(GL_SCISSOR_TEST, 0);
        glDisablei(GL_SCISSOR_TEST, 1);
        org.lwjgl.opengl.GL41C.glDepthRangeIndexed(0, .125, .625);
        org.lwjgl.opengl.GL41C.glDepthRangeIndexed(1, .25, .75);
        try (var renderer = new BackdropRenderer()) {
            assertTrue(renderer.render(target, target, new Rect(8, 8, 32, 32),
                    new BackdropStyle(4, 3, 1, 0), 1).drawn());
            var viewport = new float[4];
            org.lwjgl.opengl.GL41C.glGetFloati_v(GL_VIEWPORT, 0, viewport);
            assertArrayEquals(new float[]{1.5f, 2, 31, 32}, viewport);
            org.lwjgl.opengl.GL41C.glGetFloati_v(GL_VIEWPORT, 1, viewport);
            assertArrayEquals(new float[]{4, 5, 16, 17}, viewport);
            var scissor = new int[4];
            glGetIntegeri_v(GL_SCISSOR_BOX, 1, scissor);
            assertArrayEquals(new int[]{2, 4, 14, 17}, scissor);
            assertTrue(glIsEnabledi(GL_SCISSOR_TEST, 0));
            assertFalse(glIsEnabledi(GL_SCISSOR_TEST, 1));
            var range = new double[2];
            org.lwjgl.opengl.GL41C.glGetDoublei_v(GL_DEPTH_RANGE, 0, range);
            assertArrayEquals(new double[]{.125, .625}, range);
            org.lwjgl.opengl.GL41C.glGetDoublei_v(GL_DEPTH_RANGE, 1, range);
            assertArrayEquals(new double[]{.25, .75}, range);
            assertEquals(GL_NO_ERROR, glGetError());
        }
    }

    @Test void uniformLocationsBelongToLinkedProgramAndAreRebuiltAfterClose() throws Exception {
        var displacement=BackdropPrograms.class.getDeclaredField("displacement");displacement.setAccessible(true);
        try(var programs=new BackdropPrograms()) {
            programs.prepare();int filter=programs.filter;
            assertEquals(glGetUniformLocation(filter,"displacement"),displacement.getInt(programs));
            programs.prepare();assertEquals(filter,programs.filter);
            programs.close();assertEquals(-1,displacement.getInt(programs));
            programs.prepare();assertEquals(glGetUniformLocation(programs.filter,"displacement"),displacement.getInt(programs));
        }
    }
}
