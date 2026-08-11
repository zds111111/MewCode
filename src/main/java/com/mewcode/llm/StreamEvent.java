package com.mewcode.llm;

public sealed interface StreamEvent permits StreamEvent.TextDelta, StreamEvent.ThinkingDelta,
        StreamEvent.ToolCallStart, StreamEvent.ToolCallDelta, StreamEvent.ToolCallComplete,
        StreamEvent.UsageEvent, StreamEvent.StreamEnd, StreamEvent.Error {
    record TextDelta(String text) implements StreamEvent {
    }

    record ThinkingDelta(String text) implements StreamEvent {
    }

    record ToolCallStart(String id, String name) implements StreamEvent {
    }

    record ToolCallDelta(String id, String argumentsDelta) implements StreamEvent {
    }

    record ToolCallComplete(ToolCall toolCall) implements StreamEvent {
    }

    record UsageEvent(Usage usage) implements StreamEvent {
    }

    record StreamEnd(String stopReason, long elapsedMillis) implements StreamEvent {
    }

    record Error(String message, Throwable cause) implements StreamEvent {
        public Error(String message) {
            this(message, null);
        }
    }
}
