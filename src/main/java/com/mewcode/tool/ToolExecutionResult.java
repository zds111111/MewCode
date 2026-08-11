package com.mewcode.tool;

import java.util.Objects;

/**
 * 工具层结果，调用失败也使用值对象返回。
 */
public record ToolExecutionResult(String content, boolean isError) {
    public ToolExecutionResult {
        Objects.requireNonNull(content, "content");
    }

    public static ToolExecutionResult ok(String content) {
        return new ToolExecutionResult(content, false);
    }

    public static ToolExecutionResult error(String content) {
        return new ToolExecutionResult(content, true);
    }
}
