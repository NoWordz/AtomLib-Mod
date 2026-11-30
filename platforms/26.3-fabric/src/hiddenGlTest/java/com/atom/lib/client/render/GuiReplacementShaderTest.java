// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;
import org.lwjgl.BufferUtils;

import static org.junit.jupiter.api.Assertions.*;
import static org.lwjgl.opengl.GL33C.*;

final class GuiReplacementShaderTest extends HiddenGlFixture {
    @Test void replacementShaderWritesEveryChannelOfTransparentAndOpaquePixels() throws IOException {
        var source = framebuffer(3, 1);
        var destination = framebuffer(3, 1);
        int[][] rgba = {{17, 79, 223, 0}, {21, 135, 199, 128}, {31, 63, 127, 255}};
        var bytes = BufferUtils.createByteBuffer(12);
        for (var pixel : rgba) {
            for (int channel : pixel) bytes.put((byte) channel);
        }
        bytes.flip();
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, source.colorTexture());
        glTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 3, 1, GL_RGBA, GL_UNSIGNED_BYTE, bytes);

        String path = "/assets/atomlib/shaders/core/gui_replacement.fsh";
        int fragment;
        try (var resource = getClass().getResourceAsStream(path)) {
            assertNotNull(resource, path);
            fragment = compile(GL_FRAGMENT_SHADER, new String(resource.readAllBytes(), StandardCharsets.UTF_8));
        }
        int vertex = compile(GL_VERTEX_SHADER, """
                #version 330 core
                out vec2 texCoord0;
                void main() {
                    vec2 p = vec2((gl_VertexID << 1) & 2, gl_VertexID & 2);
                    texCoord0 = p;
                    gl_Position = vec4(p * 2.0 - 1.0, 0.0, 1.0);
                }
                """);
        int program = glCreateProgram();
        disposers.add(() -> glDeleteProgram(program));
        glAttachShader(program, vertex);
        glAttachShader(program, fragment);
        glLinkProgram(program);
        assertEquals(GL_TRUE, glGetProgrami(program, GL_LINK_STATUS), glGetProgramInfoLog(program));
        glUseProgram(program);
        glUniform1i(glGetUniformLocation(program, "Sampler0"), 0);
        glBindVertexArray(vao());
        glBindFramebuffer(GL_DRAW_FRAMEBUFFER, destination.framebuffer());
        glViewport(0, 0, 3, 1);
        glDisable(GL_BLEND);
        glDisable(GL_DITHER);
        glClearColor(1, 1, 1, 1);
        glClear(GL_COLOR_BUFFER_BIT);
        glDrawArrays(GL_TRIANGLES, 0, 3);

        for (int x = 0; x < rgba.length; x++) {
            assertArrayEquals(rgba[x], pixel(destination, x, 0), "Pixel " + x);
        }
    }

    private int compile(int type, String source) {
        int shader = glCreateShader(type);
        disposers.add(() -> glDeleteShader(shader));
        glShaderSource(shader, source);
        glCompileShader(shader);
        assertEquals(GL_TRUE, glGetShaderi(shader, GL_COMPILE_STATUS), glGetShaderInfoLog(shader));
        return shader;
    }
}
