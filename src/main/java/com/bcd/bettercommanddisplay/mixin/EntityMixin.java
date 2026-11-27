package com.bcd.bettercommanddisplay.mixin;

import com.bcd.bettercommanddisplay.client.BcdEntityHighlight;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

// 筛选器实体高亮：让匹配的实体在原版渲染管线里表现为"正在发光"，
// 直接复用原版的轮廓渲染（光灵箭效果），不改实体标记位、不发包
@Mixin(Entity.class)
public abstract class EntityMixin {
    @Inject(method = "isCurrentlyGlowing", at = @At("HEAD"), cancellable = true)
    private void bcd$entityHighlight(CallbackInfoReturnable<Boolean> cir) {
        if (BcdEntityHighlight.shouldGlow((Entity) (Object) this)) {
            cir.setReturnValue(true);
        }
    }
}
