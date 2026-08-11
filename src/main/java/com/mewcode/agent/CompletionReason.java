package com.mewcode.agent;

/**
 * 一轮 Agent Loop 结束的原因。
 */
public enum CompletionReason {
    NATURAL,
    MAX_ITERATIONS,
    UNKNOWN_TOOLS,
    CANCELLED,
    STREAM_ERROR
}
