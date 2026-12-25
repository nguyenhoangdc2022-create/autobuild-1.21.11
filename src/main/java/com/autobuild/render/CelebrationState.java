package com.autobuild.render;

public class CelebrationState {
    private static final int[] PALETTE = {
        0x4CC9F0, 0x4ADE80, 0xFACC15, 0xF472B6, 0xA78BFA, 0xFB923C
    };

    private int remainingTicks = 0;
    private boolean triggeredForCurrentDone = false;

    public void onEngineState(boolean isDone, boolean isBuilding) {
        if (isBuilding) {
            triggeredForCurrentDone = false;
            remainingTicks = 0;
        } else if (isDone && !triggeredForCurrentDone) {
            triggeredForCurrentDone = true;
            remainingTicks = 60;
        }
    }

    public boolean tickActive() {
        if (remainingTicks <= 0) return false;
        remainingTicks--;
        return true;
    }

    public int colorForStep(int index) {
        return PALETTE[Math.abs(index + remainingTicks) % PALETTE.length];
    }

    public boolean isCelebrating() {
        return remainingTicks > 0;
    }

    public void reset() {
        remainingTicks = 0;
        triggeredForCurrentDone = false;
    }
}
