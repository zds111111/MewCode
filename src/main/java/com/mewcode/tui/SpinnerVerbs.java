package com.mewcode.tui;

public final class SpinnerVerbs {
    private static final String[] FRAMES = {"|", "/", "-", "\\"};

    private SpinnerVerbs() {
    }

    public static String frame(int index) {
        return FRAMES[Math.floorMod(index, FRAMES.length)];
    }
}
