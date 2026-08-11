package com.mewcode.agent;

/** Agent 在摘要开始和结束时发送给 TUI 的状态事件。 */
public record CompactEvent(Phase phase, long beforeTokens, long afterTokens, Throwable error)
        implements AgentEvent {
    public enum Phase {
        BEFORE_AUTO,
        AFTER_AUTO,
        BEFORE_EMERGENCY,
        AFTER_EMERGENCY
    }
}
