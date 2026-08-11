package com.mewcode.mcp;

import java.util.LinkedHashMap;
import java.util.Map;

/** 已完成校验的 MCP server 配置集合。 */
public record McpConfig(Map<String, ServerConfig> servers) {
    public McpConfig {
        servers = Map.copyOf(new LinkedHashMap<>(servers == null ? Map.of() : servers));
    }
}
