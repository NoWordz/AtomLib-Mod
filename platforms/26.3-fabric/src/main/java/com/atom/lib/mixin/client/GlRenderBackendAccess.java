// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.mixin.client;

import com.mojang.renderpearl.backend.opengl.DirectStateAccess;
import com.mojang.renderpearl.backend.opengl.FrameBufferCache;
import com.mojang.renderpearl.backend.opengl.GlProgram;
import com.mojang.renderpearl.backend.opengl.GlRenderPipeline;
import com.mojang.renderpearl.frontend.FrontendGpuDevice;
import com.mojang.renderpearl.backend.api.GpuDeviceBackend;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

public final class GlRenderBackendAccess {
    private GlRenderBackendAccess() {}

    @Mixin(FrontendGpuDevice.class)
    public interface Device {
        @Accessor("backend")
        GpuDeviceBackend atomlib$backend();
    }

    @Mixin(targets = "com.mojang.renderpearl.backend.opengl.GlDevice")
    public interface GlDevice {
        @Accessor("directStateAccess")
        DirectStateAccess atomlib$directStateAccess();

        @Accessor("frameBufferCache")
        FrameBufferCache atomlib$frameBufferCache();
    }

    @Mixin(targets = "com.mojang.renderpearl.backend.opengl.GlCommandEncoder")
    public interface GlCommand {
        @Accessor("lastPipeline")
        void atomlib$setLastPipeline(GlRenderPipeline pipeline);

        @Accessor("lastProgram")
        void atomlib$setLastProgram(GlProgram program);
    }
}
