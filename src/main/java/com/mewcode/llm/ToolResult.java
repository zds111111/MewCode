package com.mewcode.llm;

import java.util.Objects;

/**
 * 工具执行结果。错误同样作为结果回灌给模型，保证会话不中断。
 */
public record ToolResult(String toolCallId, String content, boolean isError) {
    public ToolResult {
        Objects.requireNonNull(toolCallId, "toolCallId");
        Objects.requireNonNull(content, "content");
    }
}
