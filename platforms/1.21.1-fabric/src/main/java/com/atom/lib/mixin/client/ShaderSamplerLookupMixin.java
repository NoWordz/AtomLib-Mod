package com.atom.lib.mixin.client;

import com.atom.lib.client.render.SamplerLookupMode;
import net.minecraft.client.gl.GlUniform;
import net.minecraft.client.gl.ShaderProgram;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.HashMap;
import java.util.Map;

@Mixin(value = ShaderProgram.class, priority = 900)
abstract class ShaderSamplerLookupMixin {
    @Shadow
    @Final
    private int glRef;

    @Unique
    private final Map<String, Integer> atomlib$samplerLocations = new HashMap<>();

    @Inject(method = "attachReferencedShaders", at = @At("HEAD"))
    private void atomlib$invalidateSamplerLocations(CallbackInfo ci) {
        // ShaderProgram's attachment hook runs immediately before each game-managed link.
        if (atomlib$samplerLocations != null) atomlib$samplerLocations.clear();
    }

    @Redirect(method = "bind", at = @At(value = "INVOKE", target =
            "Lnet/minecraft/client/gl/GlUniform;getUniformLocation(ILjava/lang/CharSequence;)I"), require = 0)
    private int atomlib$reuseSamplerLocation(int program, CharSequence sampler) {
        if (!SamplerLookupMode.enabled() || program != glRef || !(sampler instanceof String name)) {
            return GlUniform.getUniformLocation(program, sampler);
        }
        Integer location = atomlib$samplerLocations.get(name);
        if (location != null) return location;
        int found = GlUniform.getUniformLocation(program, name);
        atomlib$samplerLocations.put(name, found);
        return found;
    }
}
