// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import java.nio.ByteBuffer;
import java.util.concurrent.atomic.AtomicInteger;
import io.github.humbleui.skija.Image;
import static org.lwjgl.opengl.GL32C.*;

/** One non-mipmapped texture, no auxiliary attachments. Destruction stays on the owning GL queue. */
final class GlLayerStorage {
    final FramebufferTarget target;
    private final AtomicInteger borrows = new AtomicInteger();
    private boolean unsubmitted;

    private GlLayerStorage(FramebufferTarget target) { this.target = target; }

    static GlLayerStorage allocate(int width, int height) {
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
            // Declare the complete single-level layout up front when core storage is available.
            if (org.lwjgl.opengl.GL.getCapabilities().OpenGL42) {
                org.lwjgl.opengl.GL42C.glTexStorage2D(GL_TEXTURE_2D, 1, GL_RGBA8, width, height);
            } else {
                glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, (ByteBuffer)null);
            }
            glBindFramebuffer(GL_FRAMEBUFFER, fbo);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
            if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) return null;
            var storage = new GlLayerStorage(new FramebufferTarget(new Object(), fbo, texture, width, height));
            complete = true;
            return storage;
        } finally {
            if (!complete) {
                glDeleteFramebuffers(fbo);
                glDeleteTextures(texture);
            }
        }
    }

    // The layer owns one immutable view until the next write or retirement.
    private Image view;

    boolean idle() { return !unsubmitted && borrows.get() == (view == null ? 0 : 1); }

    Image borrow(SkijaRenderBridge.TextureResources resources, BorrowedFrame frame) {
        if (view == null) {
            view = resources.borrowRgba8Texture(target.width(), target.height(), target.colorTexture(),
                    borrows::decrementAndGet);
            borrows.incrementAndGet();
        }
        frame.releaseAfterSubmit(null, () -> unsubmitted = false);
        unsubmitted = true;
        return view;
    }

    void beforeWrite(SkijaRenderBridge bridge) {
        finishFailedSubmit(bridge);
        if (view != null) {
            view.close();
            view = null;
        }
    }

    void finishFailedSubmit(SkijaRenderBridge bridge) {
        if (unsubmitted) {
            bridge.withTextureResources(resources -> { resources.flush(); return null; });
            unsubmitted = false;
        }
    }

    void dispose(SkijaRenderBridge bridge) {
        beforeWrite(bridge);
        if (!idle()) throw new IllegalStateException("Skija still holds the layer texture");
        bridge.releaseTarget(target.identity());
        glDeleteFramebuffers(target.framebuffer());
        glDeleteTextures(target.colorTexture());
    }
}
