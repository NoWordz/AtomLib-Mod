// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.mixin.client;

import com.mojang.blaze3d.opengl.DirectStateAccess;
import com.mojang.blaze3d.opengl.FrameBufferCache;
import com.mojang.blaze3d.opengl.GlProgram;
import com.mojang.blaze3d.pipeline.RenderPipeline;
import com.mojang.blaze3d.systems.CommandEncoder;
import com.mojang.blaze3d.systems.CommandEncoderBackend;
import com.mojang.blaze3d.systems.GpuDevice;
import com.mojang.blaze3d.systems.GpuDeviceBackend;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

public final class GlRenderBackendAccess {
    private GlRenderBackendAccess() {}

    @Mixin(GpuDevice.class)
    public interface Device {
        @Accessor("backend")
        GpuDeviceBackend atomlib$backend();
    }

    @Mixin(targets = "com.mojang.blaze3d.opengl.GlDevice")
    public interface GlDevice {
        @Accessor("directStateAccess")
        DirectStateAccess atomlib$directStateAccess();

        @Accessor("frameBufferCache")
        FrameBufferCache atomlib$frameBufferCache();
    }

    @Mixin(CommandEncoder.class)
    public interface Command {
        @Accessor("backend")
        CommandEncoderBackend atomlib$backend();
    }

    @Mixin(targets = "com.mojang.blaze3d.opengl.GlCommandEncoder")
    public interface GlCommand {
        @Accessor("lastPipeline")
        void atomlib$setLastPipeline(RenderPipeline pipeline);

        @Accessor("lastProgram")
        void atomlib$setLastProgram(GlProgram program);
    }
}
