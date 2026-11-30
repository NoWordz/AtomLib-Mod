// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.client.render;

import com.atom.lib.mixin.client.GlRenderBackendAccess;
import com.mojang.renderpearl.frontend.FrontendCommandEncoder;
import com.mojang.renderpearl.backend.opengl.FrameBufferAttachment;
import com.mojang.renderpearl.backend.opengl.GlTexture;
import java.util.List;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.textures.GpuTexture;

/** Access to the GL resources behind Blaze3D's 26.3 device facade. */
public final class OpenGlAccess {
    private OpenGlAccess() {}

    public static int framebuffer(GlTexture color, GpuTexture depth) {
        var device = ((GlRenderBackendAccess.Device) RenderSystem.getDevice()).atomlib$backend();
        if (!(device instanceof GlRenderBackendAccess.GlDevice gl)) {
            throw new IllegalStateException("Expected a Minecraft OpenGL device");
        }
        return gl.atomlib$frameBufferCache().getFbo(gl.atomlib$directStateAccess(), List.of(color), (FrameBufferAttachment) depth);
    }

    public static void invalidateEncoderState() {
        var encoder = RenderSystem.getDevice().createCommandEncoder();
        var backend = ((FrontendCommandEncoder) encoder).backend();
        if (!(backend instanceof GlRenderBackendAccess.GlCommand gl)) {
            throw new IllegalStateException("Expected a Minecraft OpenGL command encoder");
        }
        gl.atomlib$setLastPipeline(null);
        gl.atomlib$setLastProgram(null);
    }
}
