package com.autobuild.gui;

public final class FreelookState {
    private static boolean enabled = false;
    private static float camYaw = 0f;
    private static float camPitch = 0f;

    private FreelookState() {}

    public static boolean isEnabled() {
        return enabled;
    }

    public static void enable(float yaw, float pitch) {
        enabled = true;
        camYaw = yaw;
        camPitch = clampPitch(pitch);
    }

    public static void disable() {
        enabled = false;
    }

    public static void toggle(float currentYaw, float currentPitch) {
        if (enabled) {
            disable();
        } else {
            enable(currentYaw, currentPitch);
        }
    }

    public static void addDelta(double cursorDeltaX, double cursorDeltaY) {
        camYaw += (float) (cursorDeltaX * 0.15);
        camPitch = clampPitch(camPitch + (float) (cursorDeltaY * 0.15));
    }

    public static float getCamYaw() {
        return camYaw;
    }

    public static float getCamPitch() {
        return camPitch;
    }

    private static float clampPitch(float pitch) {
        return Math.max(-90f, Math.min(90f, pitch));
    }
}
