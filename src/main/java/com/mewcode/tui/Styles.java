package com.mewcode.tui;

import com.mewcode.tui.tea.ANSI256Color;
import com.mewcode.tui.tea.Style;

public final class Styles {
    public static final String USER = new ANSI256Color(39).foreground();
    public static final String ASSISTANT = new ANSI256Color(78).foreground();
    public static final String TOOL = new ANSI256Color(81).foreground();
    public static final String ERROR = Style.RED;
    public static final String MUTED = Style.GRAY;
    public static final String EMPHASIS = Style.BOLD;

    private Styles() {
    }
}
