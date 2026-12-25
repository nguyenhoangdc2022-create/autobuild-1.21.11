package com.autobuild.mixin;

import com.autobuild.gui.FreelookState;
import net.minecraft.client.render.Camera;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(Camera.class)
public abstract class CameraFreelookMixin {
    @ModifyVariable(method = "setRotation", at = @At("HEAD"), ordinal = 0, argsOnly = true)
    private float autobuild$overrideYaw(float yaw) {
        return FreelookState.isEnabled() ? FreelookState.getCamYaw() : yaw;
    }

    @ModifyVariable(method = "setRotation", at = @At("HEAD"), ordinal = 1, argsOnly = true)
    private float autobuild$overridePitch(float pitch) {
        return FreelookState.isEnabled() ? FreelookState.getCamPitch() : pitch;
    }
}
