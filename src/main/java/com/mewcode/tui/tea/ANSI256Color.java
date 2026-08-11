package com.mewcode.tui.tea;

/**
 * ANSI 256 色前景色。
 */
public record ANSI256Color(int value) {
    public ANSI256Color {
        if (value < 0 || value > 255) {
            throw new IllegalArgumentException("ANSI 256 色值必须在 0 到 255 之间");
        }
    }

    public String foreground() {
        return "\u001B[38;5;" + value + "m";
    }
}
