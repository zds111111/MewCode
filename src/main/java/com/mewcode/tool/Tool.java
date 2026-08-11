package com.mewcode.tool;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.Map;

/**
 * 所有本地工具的统一抽象。
 */
public interface Tool {
    String name();

    String description();

    Map<String, Object> schema();

    /**
     * 是否为无副作用的读取操作，可在同一批中并发执行。
     */
    boolean readOnly();

    ToolExecutionResult execute(JsonNode arguments);
}
