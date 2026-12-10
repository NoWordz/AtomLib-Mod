package com.atom.lib.probe.mixin;

import com.atom.lib.client.render.SkijaRenderBridge;
import com.atom.lib.probe.SkijaGlExperimentProbe;
import io.github.humbleui.skija.DirectContext;
import org.objectweb.asm.Opcodes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = SkijaRenderBridge.class, remap = false)
abstract class SkijaContextTimingProbe {
    @Shadow private DirectContext context;
    @Unique private long atomlib$startNanos;

    @Inject(method = "ensureContext", at = @At("HEAD"))
    private void atomlib$startContextCreation(CallbackInfo callback) {
        if (SkijaGlExperimentProbe.ENABLED && context == null) atomlib$startNanos = System.nanoTime();
    }

    @Inject(method = "ensureContext", at = @At(value = "FIELD", opcode = Opcodes.PUTFIELD,
            target = "Lcom/atom/lib/client/render/SkijaRenderBridge;context:Lio/github/humbleui/skija/DirectContext;",
            shift = At.Shift.AFTER))
    private void atomlib$endContextCreation(CallbackInfo callback) {
        if (atomlib$startNanos == 0 || context == null) return;
        System.out.println("SKIJA_GL_PROBE create_context_ns=" + (System.nanoTime() - atomlib$startNanos));
        atomlib$startNanos = 0;
    }
}
