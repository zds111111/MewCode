package com.mewcode.tui.tea;

import com.mewcode.agent.AgentEvent;

public record AgentEventMessage(AgentEvent event) implements Message {
}
