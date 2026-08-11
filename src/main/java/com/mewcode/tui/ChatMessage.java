package com.mewcode.tui;

public record ChatMessage(Kind kind, String content, long elapsedMillis, boolean isError) {
    public ChatMessage(Kind kind, String content, long elapsedMillis) {
        this(kind, content, elapsedMillis, false);
    }

    public enum Kind {
        USER,
        ASSISTANT,
        TOOL,
        TOOL_RESULT,
        ERROR
    }
}
