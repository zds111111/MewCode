package com.mewcode.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.config.ProviderConfig;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.tool.ToolRegistry;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AnthropicClientIntegrationTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void injectsToolsParsesStreamedToolUseAndFeedsBackToolResult() throws Exception {
        try (MockAnthropicServer server = new MockAnthropicServer()) {
            ProviderConfig config = new ProviderConfig(
                    "mock-anthropic",
                    "anthropic",
                    server.baseUrl(),
                    "test-key",
                    "claude-test",
                    false);
            ConversationManager conversation = new ConversationManager();
            conversation.addUserMessage("读取 spec");
            ToolRegistry registry = ToolRegistry.createDefault();

            try (AnthropicClient client = new AnthropicClient(config, "你是测试助手。")) {
                List<StreamEvent> first = collect(client.stream(
                        conversation,
                        registry.definitions(),
                        List.of("<mewcode-system-reminder>\n动态环境\n</mewcode-system-reminder>"),
                        new CancellationToken()));
                ToolCall call = first.stream()
                        .filter(StreamEvent.ToolCallComplete.class::isInstance)
                        .map(StreamEvent.ToolCallComplete.class::cast)
                        .map(StreamEvent.ToolCallComplete::toolCall)
                        .findFirst()
                        .orElseThrow(() -> new AssertionError("首轮事件：" + first));

                assertEquals("tool-1", call.id());
                assertEquals("read_file", call.name());
                assertTrue(call.arguments().contains("docs/ch3/spec.md"));
                assertPromptCaching(server.requestBodies().getFirst());
                assertUsageBeforeEnd(first, 0, 13);

                conversation.addAssistantToolCalls("", List.of(call));
                conversation.addToolResults(List.of(new ToolResult(call.id(), "spec 内容", false)));
                List<StreamEvent> second = collect(client.stream(
                        conversation,
                        registry.definitions(),
                        List.of("<mewcode-system-reminder>\n变化的环境\n</mewcode-system-reminder>"),
                        new CancellationToken()));

                assertTrue(second.stream()
                        .filter(StreamEvent.TextDelta.class::isInstance)
                        .map(StreamEvent.TextDelta.class::cast)
                        .anyMatch(delta -> delta.text().contains("工具结果")));
                assertEquals(2, server.requestBodies().size());
                String continuation = server.requestBodies().get(1);
                assertTrue(continuation.contains("\"tool_use\""));
                assertTrue(continuation.contains("\"tool_result\""));
                assertPromptCaching(continuation);
                assertUsageBeforeEnd(second, 17, 0);
            }
        }
    }

    private static void assertPromptCaching(String requestBody) throws IOException {
        JsonNode request = JSON.readTree(requestBody);
        JsonNode system = request.path("system");
        assertEquals(2, system.size());
        assertEquals("你是测试助手。", system.get(0).path("text").asText());
        assertEquals("ephemeral", system.get(0).path("cache_control").path("type").asText());
        assertTrue(system.get(1).path("text").asText().contains("mewcode-system-reminder"));
        assertFalse(system.get(1).has("cache_control"));

        JsonNode tools = request.path("tools");
        assertTrue(tools.size() > 0);
        assertEquals("ephemeral", tools.get(tools.size() - 1)
                .path("cache_control").path("type").asText());
    }

    private static void assertUsageBeforeEnd(
            List<StreamEvent> events,
            long expectedCacheRead,
            long expectedCacheCreation) {
        int usageIndex = -1;
        int endIndex = -1;
        for (int index = 0; index < events.size(); index++) {
            if (events.get(index) instanceof StreamEvent.UsageEvent usage) {
                usageIndex = index;
                assertEquals(1, usage.usage().inputTokens());
                assertEquals(1, usage.usage().outputTokens());
                assertEquals(expectedCacheRead, usage.usage().cacheReadInputTokens().orElseThrow());
                assertEquals(expectedCacheCreation, usage.usage().cacheCreationInputTokens().orElseThrow());
            }
            if (events.get(index) instanceof StreamEvent.StreamEnd) {
                endIndex = index;
            }
        }
        assertTrue(usageIndex >= 0, "缺少 UsageEvent：" + events);
        assertTrue(usageIndex < endIndex, "UsageEvent 必须先于 StreamEnd：" + events);
    }

    private static List<StreamEvent> collect(BlockingQueue<StreamEvent> events) throws Exception {
        List<StreamEvent> received = new ArrayList<>();
        while (true) {
            StreamEvent event = events.poll(10, TimeUnit.SECONDS);
            assertTrue(event != null, "Anthropic mock 流未在超时时间内结束");
            received.add(event);
            if (event instanceof StreamEvent.StreamEnd || event instanceof StreamEvent.Error) {
                return received;
            }
        }
    }

    private static final class MockAnthropicServer implements AutoCloseable {
        private final HttpServer server;
        private final AtomicInteger requestCount = new AtomicInteger();
        private final List<String> requestBodies = new ArrayList<>();

        private MockAnthropicServer() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/v1/messages", this::handleMessages);
            server.createContext("/messages", this::handleMessages);
            server.start();
        }

        String baseUrl() {
            return "http://127.0.0.1:%d".formatted(server.getAddress().getPort());
        }

        List<String> requestBodies() {
            return List.copyOf(requestBodies);
        }

        private void handleMessages(HttpExchange exchange) throws IOException {
            requestBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            byte[] body = (requestCount.getAndIncrement() == 0 ? toolUseEvents() : textEvents())
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        }

        @Override
        public void close() {
            server.stop(0);
        }

        private static String toolUseEvents() {
            return """
                    event: message_start
                    data: {"type":"message_start","message":{"id":"msg-1","type":"message","role":"assistant","content":[],"model":"claude-test","stop_reason":null,"stop_sequence":null,"usage":{"input_tokens":1,"output_tokens":1,"cache_read_input_tokens":0,"cache_creation_input_tokens":13}}}

                    event: content_block_start
                    data: {"type":"content_block_start","index":0,"content_block":{"type":"tool_use","id":"tool-1","name":"read_file","input":{}}}

                    event: content_block_delta
                    data: {"type":"content_block_delta","index":0,"delta":{"type":"input_json_delta","partial_json":"{\\"path\\":\\"docs/ch3/spec.md\\"}"}}

                    event: content_block_stop
                    data: {"type":"content_block_stop","index":0}

                    event: message_delta
                    data: {"type":"message_delta","delta":{"stop_reason":"tool_use","stop_sequence":null},"usage":{"output_tokens":1}}

                    event: message_stop
                    data: {"type":"message_stop"}

                    """;
        }

        private static String textEvents() {
            return """
                    event: message_start
                    data: {"type":"message_start","message":{"id":"msg-2","type":"message","role":"assistant","content":[],"model":"claude-test","stop_reason":null,"stop_sequence":null,"usage":{"input_tokens":1,"output_tokens":1,"cache_read_input_tokens":17,"cache_creation_input_tokens":0}}}

                    event: content_block_start
                    data: {"type":"content_block_start","index":0,"content_block":{"type":"text","text":""}}

                    event: content_block_delta
                    data: {"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"已根据工具结果总结。"}}

                    event: content_block_stop
                    data: {"type":"content_block_stop","index":0}

                    event: message_delta
                    data: {"type":"message_delta","delta":{"stop_reason":"end_turn","stop_sequence":null},"usage":{"output_tokens":1}}

                    event: message_stop
                    data: {"type":"message_stop"}

                    """;
        }
    }
}
