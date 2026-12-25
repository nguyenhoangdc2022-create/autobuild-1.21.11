package com.autobuild.mixin;

import com.autobuild.gui.FreelookState;
import net.minecraft.client.network.ClientPlayerEntity;
import net.minecraft.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Entity.class)
public abstract class EntityTurnMixin {
    @Inject(method = "changeLookDirection", at = @At("HEAD"), cancellable = true)
    private void autobuild$freelookTurn(double cursorDeltaX, double cursorDeltaY, CallbackInfo ci) {
        if (FreelookState.isEnabled() && (Object) this instanceof ClientPlayerEntity) {
            FreelookState.addDelta(cursorDeltaX, cursorDeltaY);
            ci.cancel();
        }
    }
}
