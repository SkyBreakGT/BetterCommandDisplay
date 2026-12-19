package com.bcd.bettercommanddisplay.mixin;

import com.bcd.bettercommanddisplay.client.BcdEntityHighlight;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(Entity.class)
public abstract class EntityMixin {
    @Inject(method = "isCurrentlyGlowing", at = @At("HEAD"), cancellable = true)
    private void bcd$entityHighlight(CallbackInfoReturnable<Boolean> cir) {
        if (BcdEntityHighlight.shouldGlow((Entity) (Object) this)) {
            cir.setReturnValue(true);
        }
    }
}
