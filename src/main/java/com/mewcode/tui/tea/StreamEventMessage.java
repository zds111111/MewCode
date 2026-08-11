package com.mewcode.tui.tea;

import com.mewcode.llm.StreamEvent;

public record StreamEventMessage(StreamEvent event) implements Message {
}
