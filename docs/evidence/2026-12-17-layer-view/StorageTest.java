package com.atom.lib.client.render;
import org.junit.jupiter.api.Test;
import static org.lwjgl.opengl.GL32C.*;
import static org.junit.jupiter.api.Assertions.*;
class StorageTest extends Fixture42 {
    @Test void allocation() throws Exception {
        var csv = new StringBuilder("round,immutable,ns\n");
        for(int i=-40;i<400;i++) for(int j=0;j<2;j++){
            boolean immutable=((i+j)&1)==0;
            glFinish();
            long start=System.nanoTime();
            var target=immutable?GlLayerStorage.allocate(728,324).target:MutableStorage.allocate(728,324).target;
            glClearColor(1,0,0,1);
            glClear(GL_COLOR_BUFFER_BIT);
            glFinish();
            long ns=System.nanoTime()-start;
            assertEquals(immutable?1:0,glGetTexParameteri(GL_TEXTURE_2D,org.lwjgl.opengl.GL42C.GL_TEXTURE_IMMUTABLE_FORMAT));
            assertArrayEquals(new int[]{255,0,0,255},pixel(target,0,0));
            glDeleteFramebuffers(target.framebuffer());
            glDeleteTextures(target.colorTexture());
            if(i>=0)csv.append(i).append(",").append(immutable).append(",").append(ns).append("\n");
        }
        java.nio.file.Files.writeString(java.nio.file.Path.of(System.getProperty("atomlib.backdropEvidence")).getParent().resolve("storage.csv"),csv);
    }
}
