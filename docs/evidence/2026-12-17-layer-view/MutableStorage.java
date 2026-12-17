// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicInteger;
import io.github.humbleui.skija.Image;
import static org.lwjgl.opengl.GL32C.*;

/** One non-mipmapped texture, no auxiliary attachments. Destruction stays on the owning GL queue. */
final class MutableStorage {
    final FramebufferTarget target;
    private final AtomicInteger borrows = new AtomicInteger();
    private boolean unsubmitted;

    private MutableStorage(FramebufferTarget target) { this.target = target; }

    static MutableStorage allocate(int width, int height) {
        int limit = glGetInteger(GL_MAX_TEXTURE_SIZE);
        if (width > limit || height > limit) return null;
        int texture = glGenTextures();
        int fbo = glGenFramebuffers();
        boolean complete = false;
        try {
            if (texture == 0 || fbo == 0) return null;
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(GL_TEXTURE_2D, texture);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAX_LEVEL, 0);
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer)null);
            glBindFramebuffer(GL_FRAMEBUFFER, fbo);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
            if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) return null;
            var storage = new MutableStorage(new FramebufferTarget(new Object(), fbo, texture, width, height));
            complete = true;
            return storage;
        } finally {
            if (!complete) {
                glDeleteFramebuffers(fbo);
                glDeleteTextures(texture);
            }
        }
    }

}
