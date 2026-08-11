package com.mewcode.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.tool.ToolExecutionResult;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpToolTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void adaptsMetadataAndRejectsIllegalNames() {
        McpSchema.Tool tool = tool("echo", "", Map.of(), true);
        McpTool adapted = McpTool.adaptTool("server", tool, resultSession()).orElseThrow();

        assertEquals("mcp__server__echo", adapted.name());
        assertTrue(adapted.description().contains("server"));
        assertEquals(Map.of("type", "object"), adapted.schema());
        assertTrue(adapted.readOnly());

        assertTrue(McpTool.adaptTool("bad.server", tool, resultSession()).isEmpty());
        assertTrue(McpTool.adaptTool("server", tool("bad.tool", "x", Map.of(), false), resultSession()).isEmpty());
    }

    @Test
    void executesTextBlocksMapsErrorsAndDropsNonText() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        McpSession session = new McpSession() {
            @Override
            public McpSchema.CallToolResult callTool(String name, Map<String, Object> arguments) {
                calls.incrementAndGet();
                assertEquals("echo", name);
                assertEquals("hello", arguments.get("message"));
                return new McpSchema.CallToolResult(
                        List.of(
                                new McpSchema.TextContent("first"),
                                new McpSchema.ImageContent(null, "ignored", "image/png"),
                                new McpSchema.TextContent("second")),
                        true,
                        null,
                        Map.of());
            }

            @Override
            public void close() {
            }
        };
        McpTool tool = McpTool.adaptTool("result_case", tool("echo", "Echo", Map.of("type", "object"), false), session)
                .orElseThrow();

        ToolExecutionResult result = tool.execute(JSON.readTree("{\"message\":\"hello\"}"));

        assertEquals(1, calls.get());
        assertEquals("first\nsecond", result.content());
        assertTrue(result.isError());
    }

    @Test
    void convertsExceptionsAndTimeoutsIntoToolErrors() throws Exception {
        McpTool failing = McpTool.adaptTool("failing", tool("echo", "Echo", Map.of(), false), new McpSession() {
            @Override
            public McpSchema.CallToolResult callTool(String name, Map<String, Object> arguments) {
                throw new IllegalStateException("连接断开");
            }

            @Override
            public void close() {
            }
        }).orElseThrow();
        ToolExecutionResult failure = failing.execute(JSON.readTree("{}"));
        assertTrue(failure.isError());
        assertTrue(failure.content().contains("连接断开"));

        McpTool slow = McpTool.adaptTool(
                "slow",
                tool("echo", "Echo", Map.of(), false),
                new McpSession() {
                    @Override
                    public McpSchema.CallToolResult callTool(String name, Map<String, Object> arguments)
                            throws InterruptedException {
                        Thread.sleep(1_000);
                        return McpSchema.CallToolResult.builder().addTextContent("late").build();
                    }

                    @Override
                    public void close() {
                    }
                },
                Duration.ofMillis(50)).orElseThrow();

        ToolExecutionResult timeout = slow.execute(JSON.readTree("{}"));
        assertTrue(timeout.isError());
        assertTrue(timeout.content().contains("超时"));
    }

    @Test
    @Timeout(2)
    void nullAnnotationsRemainNonReadOnly() {
        McpTool tool = McpTool.adaptTool("null_annotations", tool("echo", "Echo", Map.of(), null), resultSession())
                .orElseThrow();

        assertFalse(tool.readOnly());
    }

    private static McpSchema.Tool tool(
            String name,
            String description,
            Map<String, Object> schema,
            Boolean readOnly) {
        McpSchema.Tool.Builder builder = McpSchema.Tool.builder(name)
                .description(description)
                .inputSchema(schema);
        if (readOnly != null) {
            builder.annotations(McpSchema.ToolAnnotations.builder().readOnlyHint(readOnly).build());
        }
        return builder.build();
    }

    private static McpSession resultSession() {
        return new McpSession() {
            @Override
            public McpSchema.CallToolResult callTool(String name, Map<String, Object> arguments) {
                return McpSchema.CallToolResult.builder().addTextContent("ok").build();
            }

            @Override
            public void close() {
            }
        };
    }
}
