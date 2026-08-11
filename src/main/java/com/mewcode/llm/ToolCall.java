package com.mewcode.llm;

import java.util.Objects;

/**
 * 模型发起的一次工具调用，arguments 保留原始 JSON 方便按协议回灌。
 */
public record ToolCall(String id, String name, String arguments) {
    public ToolCall {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(name, "name");
        arguments = arguments == null || arguments.isBlank() ? "{}" : arguments;
    }
}
