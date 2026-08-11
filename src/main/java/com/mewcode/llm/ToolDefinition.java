package com.mewcode.llm;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/**
 * 与协议无关的工具定义，适配器负责转换为供应商 SDK 所需类型。
 */
public record ToolDefinition(String name, String description, Map<String, Object> inputSchema) {
    public ToolDefinition {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(description, "description");
        inputSchema = Collections.unmodifiableMap(new LinkedHashMap<>(
                Objects.requireNonNull(inputSchema, "inputSchema")));
    }
}
