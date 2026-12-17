// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render.internal;

import com.atom.lib.client.render.FramebufferTarget;
import org.lwjgl.opengl.GL;
import org.lwjgl.opengl.GL45C;
import static org.lwjgl.opengl.GL33C.*;

/** Called inside a captured scope. Leaves the validated FBO and texture bound on unit zero. */
public final class GlTargetValidation {
    private GlTargetValidation() {}

    public static String validate(FramebufferTarget target, boolean requireSingleSample) {
        if (!glIsFramebuffer(target.framebuffer())) return "Host framebuffer does not exist";
        glBindFramebuffer(GL_FRAMEBUFFER, target.framebuffer());
        if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) return "Host framebuffer incomplete";
        if (requireSingleSample && glGetInteger(GL_SAMPLES) != 0) return "Multisample framebuffer unsupported";
        if (color(GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE) != GL_TEXTURE ||
                color(GL_FRAMEBUFFER_ATTACHMENT_OBJECT_NAME) != target.colorTexture()) return "Framebuffer attachment identity mismatch";
        if (color(GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_CUBE_MAP_FACE) != 0 ||
                color(GL_FRAMEBUFFER_ATTACHMENT_LAYERED) != 0 || color(GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LAYER) != 0 ||
                color(GL_FRAMEBUFFER_ATTACHMENT_TEXTURE_LEVEL) != 0) return "Expected a level-zero 2D attachment";
        var caps = GL.getCapabilities();
        if ((caps.OpenGL45 || caps.GL_ARB_direct_state_access) &&
                GL45C.glGetTextureParameteri(target.colorTexture(), GL45C.GL_TEXTURE_TARGET) != GL_TEXTURE_2D)
            return "Expected a 2D texture";
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, target.colorTexture());
        if (glGetInteger(GL_TEXTURE_BINDING_2D) != target.colorTexture() ||
                glGetTexLevelParameteri(GL_TEXTURE_2D, 0, GL_TEXTURE_INTERNAL_FORMAT) != GL_RGBA8 ||
                glGetTexLevelParameteri(GL_TEXTURE_2D, 0, GL_TEXTURE_WIDTH) != target.width() ||
                glGetTexLevelParameteri(GL_TEXTURE_2D, 0, GL_TEXTURE_HEIGHT) != target.height())
            return "Expected reported-size RGBA8 2D texture";
        return null;
    }

    public static int stencilBits() {
        return glGetFramebufferAttachmentParameteri(GL_FRAMEBUFFER, GL_STENCIL_ATTACHMENT,
                GL_FRAMEBUFFER_ATTACHMENT_OBJECT_TYPE) == GL_NONE ? 0 :
                glGetFramebufferAttachmentParameteri(GL_FRAMEBUFFER, GL_STENCIL_ATTACHMENT, GL_FRAMEBUFFER_ATTACHMENT_STENCIL_SIZE);
    }

    private static int color(int parameter) {
        return glGetFramebufferAttachmentParameteri(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, parameter);
    }
}
