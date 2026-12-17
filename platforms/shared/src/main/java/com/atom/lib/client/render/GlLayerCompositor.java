// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.client.render.internal.GlTargetValidation;
import com.atom.lib.geometry.Rect;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL41C;
import static org.lwjgl.opengl.GL33C.*;

/** Per-device GL 3.2 compositor. Never binds the destination for rendering until all inputs are ready. */
final class GlLayerCompositor implements AutoCloseable {
    private int program, vao, origin, opacity;
    private LayerPresentation failure;

    LayerPresentation draw(FramebufferTarget source, FramebufferTarget dest, Rect bounds, float alpha) {
        if (failure != null) return failure;
        if (alpha == 0 || bounds.right() <= 0 || bounds.bottom() <= 0 || bounds.x() >= dest.width() || bounds.y() >= dest.height())
            return LayerPresentation.skipped("Empty coverage");
        var caps = GL.getCapabilities();
        if (!caps.OpenGL32) return LayerPresentation.skipped("Requires GL 3.2 core");
        int x = (int)bounds.x(), y = dest.height() - (int)bounds.y() - source.height();
        int left = Math.max(0,x), bottom = Math.max(0,y);
        int right = Math.min(dest.width(), x+source.width()), top = Math.min(dest.height(), y+source.height());
        if (glIsEnabled(GL_SCISSOR_TEST)) {
            int[] box = new int[4];
            glGetIntegerv(GL_SCISSOR_BOX, box);
            left = Math.max(left,box[0]);
            bottom = Math.max(bottom,box[1]);
            right = (int)Math.min(right,(long)box[0]+box[2]);
            top = (int)Math.min(top,(long)box[1]+box[3]);
            if (left >= right || bottom >= top) return LayerPresentation.skipped("Scissor excludes layer");
        }
        try (var scope = GlStateScope.captureLayer()) {
            String invalid = GlTargetValidation.validate(dest,true);
            if (invalid != null) return LayerPresentation.skipped(invalid);
            if (program == 0) {
                try { prepare(); }
                catch (IOException e) {
                    close();
                    failure = LayerPresentation.skipped(e.getMessage());
                    return failure;
                }
            }
            glDisable(GL_DEPTH_TEST);
            glDisable(GL_CULL_FACE);
            glDisable(GL_STENCIL_TEST);
            glDisable(GL_RASTERIZER_DISCARD);
            glDisable(GL_FRAMEBUFFER_SRGB);
            glDisable(GL_COLOR_LOGIC_OP);
            glDisable(GL_DITHER);
            glDisable(GL_SAMPLE_ALPHA_TO_COVERAGE);
            glDisable(GL_SAMPLE_COVERAGE);
            glDisable(GL_SAMPLE_MASK);
            int clips = glGetInteger(GL_MAX_CLIP_DISTANCES);
            for (int i=0; i<clips; i++) glDisable(GL_CLIP_DISTANCE0+i);
            glPolygonMode(GL_FRONT_AND_BACK,GL_FILL);
            if (caps.OpenGL41 || caps.GL_ARB_viewport_array)
                GL41C.glViewportIndexedf(0,left,bottom,right-left,top-bottom);
            else glViewport(left,bottom,right-left,top-bottom);
            glUseProgram(program);
            glBindVertexArray(vao);
            glUniform2i(origin,x,y);
            // Skia modulates an RGBA8 image by the paint's byte alpha.
            glUniform1f(opacity,Math.round(alpha * 255f) / 255f);
            glActiveTexture(GL_TEXTURE0);
            if (caps.OpenGL33 || caps.GL_ARB_sampler_objects) glBindSampler(0,0);
            glBindTexture(GL_TEXTURE_2D,source.colorTexture());
            glEnable(GL_BLEND);
            glBlendEquation(GL_FUNC_ADD);
            glBlendFunc(GL_ONE,GL_ONE_MINUS_SRC_ALPHA);
            glColorMask(true,true,true,true);
            int[] prior = new int[glGetInteger(GL_MAX_DRAW_BUFFERS)];
            for (int i=0; i<prior.length; i++) prior[i] = glGetInteger(GL_DRAW_BUFFER0+i);
            try {
                glDrawBuffer(GL_COLOR_ATTACHMENT0);
                glDrawArrays(GL_TRIANGLES,0,3);
            } finally { glDrawBuffers(prior); }
            return LayerPresentation.DRAWN;
        }
    }

    private void prepare() throws IOException {
        int vertex = compile(GL_VERTEX_SHADER,"backdrop/fullscreen.vert");
        int fragment = 0;
        try {
            fragment = compile(GL_FRAGMENT_SHADER,"layer/composite.frag");
            program = glCreateProgram();
            glAttachShader(program,vertex);
            glAttachShader(program,fragment);
            glLinkProgram(program);
            if (glGetProgrami(program,GL_LINK_STATUS) != GL_TRUE)
                throw new IOException("Layer shader link failed: " + glGetProgramInfoLog(program));
            glUseProgram(program);
            origin = glGetUniformLocation(program,"origin");
            opacity = glGetUniformLocation(program,"opacity");
            int image = glGetUniformLocation(program,"sourceImage");
            if (origin < 0 || opacity < 0 || image < 0) throw new IOException("Layer shader uniforms missing");
            glUniform1i(image,0);
            vao = glGenVertexArrays();
            if (vao == 0) throw new IOException("Layer VAO unavailable");
        } finally {
            glDeleteShader(vertex);
            if (fragment != 0) glDeleteShader(fragment);
        }
    }

    private static int compile(int type, String path) throws IOException {
        String source;
        try (var in = GlLayerCompositor.class.getResourceAsStream("/assets/atomlib/shaders/" + path)) {
            if (in == null) throw new IOException("Missing layer shader: " + path);
            source = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        // Reuse the existing fullscreen triangle without changing the backdrop program's version.
        if (type == GL_VERTEX_SHADER) source = source.replace("#version 330 core", "#version 150 core");
        int shader = glCreateShader(type);
        glShaderSource(shader,source);
        glCompileShader(shader);
        if (glGetShaderi(shader,GL_COMPILE_STATUS) == GL_TRUE) return shader;
        String log = glGetShaderInfoLog(shader);
        glDeleteShader(shader);
        throw new IOException("Layer shader compile failed " + path + ": " + log);
    }

    @Override public void close() {
        if (vao != 0) glDeleteVertexArrays(vao);
        if (program != 0) glDeleteProgram(program);
        program = vao = 0;
    }
}
