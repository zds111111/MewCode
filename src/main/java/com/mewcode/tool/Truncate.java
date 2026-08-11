package com.mewcode.tool;

import java.nio.charset.StandardCharsets;

final class Truncate {
    private static final String MARKER = "\n[truncated]";

    private Truncate() {
    }

    static String byLinesAndBytes(String text, int maxLines, int maxBytes) {
        int lineCount = 0;
        int byteCount = 0;
        int offset = 0;
        while (offset < text.length()) {
            int codePoint = text.codePointAt(offset);
            if (codePoint == '\n') {
                lineCount++;
                if (lineCount >= maxLines) {
                    return text.substring(0, offset + 1) + MARKER;
                }
            }
            int bytes = new String(Character.toChars(codePoint)).getBytes(StandardCharsets.UTF_8).length;
            if (byteCount + bytes > maxBytes) {
                return text.substring(0, offset) + MARKER;
            }
            byteCount += bytes;
            offset += Character.charCount(codePoint);
        }
        return text;
    }
}
