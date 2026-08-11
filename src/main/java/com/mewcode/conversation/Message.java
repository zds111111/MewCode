package com.mewcode.conversation;

import com.mewcode.llm.ToolCall;
import com.mewcode.llm.ToolResult;

import java.util.List;
import java.util.Objects;

public record Message(Role role, String content, List<ToolCall> toolCalls, List<ToolResult> toolResults) {
    public enum Role {
        USER,
        ASSISTANT,
        TOOL
    }

    public Message {
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(content, "content");
        toolCalls = List.copyOf(Objects.requireNonNull(toolCalls, "toolCalls"));
        toolResults = List.copyOf(Objects.requireNonNull(toolResults, "toolResults"));
    }

    public Message(Role role, String content) {
        this(role, content, List.of(), List.of());
    }

    public static Message user(String text) {
        return new Message(Role.USER, text);
    }

    public static Message assistant(String text) {
        return new Message(Role.ASSISTANT, text);
    }
}
