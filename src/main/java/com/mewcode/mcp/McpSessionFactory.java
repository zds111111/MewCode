package com.mewcode.mcp;

import io.modelcontextprotocol.spec.McpSchema;

import java.util.List;

/** 创建并初始化 MCP 会话的边界。 */
interface McpSessionFactory {
    ConnectedServer connect(String name, ServerConfig config, String version) throws Exception;

    record ConnectedServer(McpSession session, List<McpSchema.Tool> tools) {
        public ConnectedServer {
            tools = List.copyOf(tools == null ? List.of() : tools);
        }
    }
}
