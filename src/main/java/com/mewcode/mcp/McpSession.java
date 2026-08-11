package com.mewcode.mcp;

import io.modelcontextprotocol.spec.McpSchema;

import java.util.Map;

/** 屏蔽 SDK 连接细节的最小远端会话能力，便于单元测试注入 stub。 */
interface McpSession extends AutoCloseable {
    McpSchema.CallToolResult callTool(String name, Map<String, Object> arguments) throws Exception;

    @Override
    void close() throws Exception;
}
