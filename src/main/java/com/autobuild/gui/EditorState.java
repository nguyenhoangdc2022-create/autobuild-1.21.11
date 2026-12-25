package com.autobuild.gui;

public class EditorState {
    public enum Tool { MOVE, ROTATE, MIRROR }
    public enum Handle { NONE, X, Y, Z }

    public Tool tool = Tool.MOVE;
    public Handle activeHandle = Handle.NONE;
    public boolean snapToGrid = true;
    public boolean mirroredX = false;
    public boolean mirroredZ = false;
    public float orbitYaw = 35f;
    public float orbitPitch = 25f;
    public float orbitDistance = 16f;

    public void cycleTool() {
        Tool[] values = Tool.values();
        tool = values[(tool.ordinal() + 1) % values.length];
        activeHandle = Handle.NONE;
    }

    public void orbitBy(double dx, double dy) {
        orbitYaw += (float) (dx * 0.4);
        orbitPitch = Math.max(-85f, Math.min(85f, orbitPitch + (float) (dy * 0.4)));
    }

    public void zoomBy(double scrollDelta) {
        orbitDistance = Math.max(4f, Math.min(64f, orbitDistance - (float) (scrollDelta * 1.5)));
    }

    public int snap(double value) {
        return snapToGrid ? (int) Math.floor(value) : (int) Math.round(value);
    }

    public int[] applyOffset(int x, int y, int z, int delta) {
        return switch (activeHandle) {
            case X -> new int[]{x + delta, y, z};
            case Y -> new int[]{x, y + delta, z};
            case Z -> new int[]{x, y, z + delta};
            case NONE -> new int[]{x, y, z};
        };
    }

    public void resetCamera() {
        orbitYaw = 35f;
        orbitPitch = 25f;
        orbitDistance = 16f;
    }
}
