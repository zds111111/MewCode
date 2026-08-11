package com.mewcode.session;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.mewcode.conversation.Message;
import com.mewcode.llm.ToolCall;
import com.mewcode.llm.ToolResult;

import java.util.List;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record Entry(
        String type,
        String role,
        String content,
        @JsonProperty("tool_calls") List<ToolCall> toolCalls,
        @JsonProperty("tool_results") List<ToolResult> toolResults,
        long ts,
        String model) {

    static Entry message(Message message, String model) {
        return new Entry(
                null,
                message.role().name().toLowerCase(),
                message.content(),
                message.toolCalls().isEmpty() ? null : message.toolCalls(),
                message.toolResults().isEmpty() ? null : message.toolResults(),
                System.currentTimeMillis() / 1_000,
                model);
    }

    static Entry compactMarker() {
        return new Entry("compact", null, null, null, null, System.currentTimeMillis() / 1_000, null);
    }

    Message toMessage() {
        return new Message(
                Message.Role.valueOf(role.toUpperCase()),
                content == null ? "" : content,
                toolCalls == null ? List.of() : toolCalls,
                toolResults == null ? List.of() : toolResults);
    }
}
