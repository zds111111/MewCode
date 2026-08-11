package com.mewcode.command;

import java.util.Locale;

/** 解析输入是否为可分发的斜杠命令，不执行任何命令。 */
public final class Dispatch {
    private Dispatch() {
    }

    public static Parsed parse(String input) {
        if (input == null || input.isBlank() || !input.startsWith("/")) {
            return new Parsed("", "", false);
        }
        if (input.indexOf('\n') >= 0 || input.indexOf('\r') >= 0) {
            return new Parsed("", "", true);
        }
        String rest = input.substring(1);
        int separator = firstWhitespace(rest);
        if (separator < 0) {
            return new Parsed(rest.toLowerCase(Locale.ROOT), "", true);
        }
        return new Parsed(
                rest.substring(0, separator).toLowerCase(Locale.ROOT),
                rest.substring(separator).strip(),
                true);
    }

    private static int firstWhitespace(String text) {
        for (int index = 0; index < text.length(); index++) {
            if (Character.isWhitespace(text.charAt(index))) {
                return index;
            }
        }
        return -1;
    }

    public record Parsed(String name, String arguments, boolean slashInput) {
    }
}
