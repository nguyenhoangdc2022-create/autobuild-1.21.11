package com.autobuild.mixin;

import com.autobuild.builder.SafeWalkState;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.player.PlayerEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(PlayerEntity.class)
public abstract class PlayerSafeWalkMixin {
    @Inject(method = "clipAtLedge", at = @At("HEAD"), cancellable = true)
    private void autobuild$safeWalk(CallbackInfoReturnable<Boolean> cir) {
        if ((Object) this instanceof ClientPlayerEntity && SafeWalkState.shouldClipAtLedge(false)) {
            cir.setReturnValue(true);
        }
    }
}
