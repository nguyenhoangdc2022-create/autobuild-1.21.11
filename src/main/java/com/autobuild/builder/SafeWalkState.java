package com.autobuild.builder;

public final class SafeWalkState {
    private static volatile boolean active = false;
    private static volatile boolean allowLedgeDrop = false;

    private SafeWalkState() {}

    public static boolean isActive() {
        return active;
    }

    public static void setActive(boolean value) {
        active = value;
        if (!value) {
            allowLedgeDrop = false;
        }
    }

    public static void setAllowLedgeDrop(boolean value) {
        allowLedgeDrop = value;
    }

    public static boolean shouldClipAtLedge(boolean playerSneaking) {
        return playerSneaking || (active && !allowLedgeDrop);
    }

    public static void reset() {
        active = false;
        allowLedgeDrop = false;
    }
}
