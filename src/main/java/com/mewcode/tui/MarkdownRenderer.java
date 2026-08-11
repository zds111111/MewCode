package com.mewcode.tui;

import com.github.ajalt.mordant.internal.MppInternalKt;
import com.github.ajalt.mordant.markdown.Markdown;
import com.github.ajalt.mordant.rendering.AnsiLevel;
import com.github.ajalt.mordant.rendering.Theme;
import com.github.ajalt.mordant.terminal.Terminal;

/**
 * 将模型完成后的 Markdown 回复渲染为适配当前终端宽度的 ANSI 富文本。
 */
public final class MarkdownRenderer {
    private MarkdownRenderer() {
    }

    public static String render(String markdown, int width) {
        Terminal terminal = new Terminal(
                AnsiLevel.ANSI256,
                Theme.Companion.getDefault(),
                Math.max(20, width),
                null,
                null,
                null,
                false,
                4,
                false,
                MppInternalKt.getSTANDARD_TERM_INTERFACE());
        return terminal.render(new Markdown(markdown, false, false)).stripTrailing();
    }
}
