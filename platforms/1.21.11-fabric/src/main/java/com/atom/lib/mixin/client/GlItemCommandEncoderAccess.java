// SPDX-License-Identifier: Apache-2.0
package com.atom.lib.mixin.client;

import com.mojang.blaze3d.opengl.GlCommandEncoder;
import com.mojang.blaze3d.opengl.GlProgram;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(GlCommandEncoder.class)
public interface GlItemCommandEncoderAccess {
    @Accessor("lastProgram")
    void atomlib$setLastProgram(GlProgram program);
}
