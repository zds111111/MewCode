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

class OpenAiClientIntegrationTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void sendsStableAndDynamicSystemMessagesAndMapsCacheMetrics() throws Exception {
        try (MockOpenAiServer server = new MockOpenAiServer()) {
            ProviderConfig config = config(server, "openai");
            ConversationManager conversation = conversation();

            try (OpenAiClient client = new OpenAiClient(config, "稳定系统提示")) {
                List<StreamEvent> events = collect(client.stream(
                        conversation,
                        ToolRegistry.createDefault().definitions(),
                        List.of("<mewcode-system-reminder>动态环境</mewcode-system-reminder>"),
                        new CancellationToken()));

                assertTrue(events.stream()
                        .filter(StreamEvent.TextDelta.class::isInstance)
                        .map(StreamEvent.TextDelta.class::cast)
                        .anyMatch(delta -> delta.text().contains("first")));
                assertUsageBeforeEnd(events, 17L, 4L);
            }

            assertSystemMessageOrder(server.requestBodies().getFirst());
        }
    }

    @Test
    void leavesCacheMetricsUnavailableWhenTheResponseOmitsThem() throws Exception {
        try (MockOpenAiServer server = new MockOpenAiServer()) {
            ProviderConfig config = config(server, "openai");
            ConversationManager conversation = conversation();

            try (OpenAiClient client = new OpenAiClient(config, "稳定系统提示")) {
                collect(client.stream(conversation, List.of(), List.of(), new CancellationToken()));
                List<StreamEvent> events = collect(client.stream(
                        conversation,
                        List.of(),
                        List.of("<mewcode-system-reminder>变化环境</mewcode-system-reminder>"),
                        new CancellationToken()));

                assertUsageBeforeEnd(events, null, null);
            }
        }
    }

    @Test
    void openAiCompatibleClientForwardsDynamicSystemMessages() throws Exception {
        try (MockOpenAiServer server = new MockOpenAiServer()) {
            ProviderConfig config = config(server, "openai-compat");
            ConversationManager conversation = conversation();

            try (OpenAiCompatClient client = new OpenAiCompatClient(config, "稳定系统提示")) {
                List<StreamEvent> events = collect(client.stream(
                        conversation,
                        List.of(),
                        List.of("<mewcode-system-reminder>兼容端动态环境</mewcode-system-reminder>"),
                        new CancellationToken()));

                assertUsageBeforeEnd(events, 17L, 4L);
            }

            assertSystemMessageOrder(server.requestBodies().getFirst());
        }
    }

    private static ProviderConfig config(MockOpenAiServer server, String protocol) {
        return new ProviderConfig(
                "mock-openai",
                protocol,
                server.baseUrl(),
                "test-key",
                "mock-model",
                false);
    }

    private static ConversationManager conversation() {
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage("请读取项目结构");
        return conversation;
    }

    private static void assertSystemMessageOrder(String requestBody) throws IOException {
        JsonNode request = JSON.readTree(requestBody);
        JsonNode messages = request.path("messages");
        assertEquals("system", messages.get(0).path("role").asText());
        assertEquals("稳定系统提示", messages.get(0).path("content").asText());
        assertEquals("system", messages.get(1).path("role").asText());
        assertTrue(messages.get(1).path("content").asText().contains("mewcode-system-reminder"));
        assertEquals("user", messages.get(2).path("role").asText());
        assertFalse(requestBody.contains("cache_control"));
        assertFalse(requestBody.contains("cache_key"));
        assertFalse(requestBody.contains("cache_retention"));
    }

    private static void assertUsageBeforeEnd(
            List<StreamEvent> events,
            Long expectedCacheRead,
            Long expectedCacheCreation) {
        int usageIndex = -1;
        int endIndex = -1;
        for (int index = 0; index < events.size(); index++) {
            if (events.get(index) instanceof StreamEvent.UsageEvent usage) {
                usageIndex = index;
                assertEquals(11, usage.usage().inputTokens());
                assertEquals(5, usage.usage().outputTokens());
                if (expectedCacheRead == null) {
                    assertTrue(usage.usage().cacheReadInputTokens().isEmpty());
                    assertTrue(usage.usage().cacheCreationInputTokens().isEmpty());
                } else {
                    assertEquals(expectedCacheRead.longValue(),
                            usage.usage().cacheReadInputTokens().orElseThrow());
                    assertEquals(expectedCacheCreation.longValue(),
                            usage.usage().cacheCreationInputTokens().orElseThrow());
                }
            }
            if (events.get(index) instanceof StreamEvent.StreamEnd) {
                endIndex = index;
            }
        }
        assertTrue(usageIndex >= 0, "missing UsageEvent: " + events);
        assertTrue(usageIndex < endIndex, "UsageEvent must precede StreamEnd: " + events);
    }

    private static List<StreamEvent> collect(BlockingQueue<StreamEvent> events) throws Exception {
        List<StreamEvent> received = new ArrayList<>();
        while (true) {
            StreamEvent event = events.poll(10, TimeUnit.SECONDS);
            assertTrue(event != null, "OpenAI mock stream did not finish in time");
            received.add(event);
            if (event instanceof StreamEvent.StreamEnd || event instanceof StreamEvent.Error) {
                return received;
            }
        }
    }

    private static final class MockOpenAiServer implements AutoCloseable {
        private final HttpServer server;
        private final AtomicInteger requestCount = new AtomicInteger();
        private final List<String> requestBodies = new ArrayList<>();

        private MockOpenAiServer() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/v1/chat/completions", this::handleCompletions);
            server.createContext("/chat/completions", this::handleCompletions);
            server.start();
        }

        String baseUrl() {
            return "http://127.0.0.1:%d".formatted(server.getAddress().getPort());
        }

        List<String> requestBodies() {
            return List.copyOf(requestBodies);
        }

        private void handleCompletions(HttpExchange exchange) throws IOException {
            requestBodies.add(new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            int index = requestCount.getAndIncrement();
            byte[] body = events(index == 1 ? "second" : "first", index != 1).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        }

        @Override
        public void close() {
            server.stop(0);
        }

        private static String events(String text, boolean includeCacheMetrics) {
            String usage = includeCacheMetrics
                    ? """
                    {"prompt_tokens":11,"completion_tokens":5,"total_tokens":16,
                    "prompt_tokens_details":{"cached_tokens":17,"cache_write_tokens":4}}"""
                    : """
                    {"prompt_tokens":11,"completion_tokens":5,"total_tokens":16}""";
            return """
                    data: {"id":"chatcmpl-1","object":"chat.completion.chunk","created":0,"model":"mock-model","choices":[{"index":0,"delta":{"role":"assistant","content":"%s"},"finish_reason":null}]}

                    data: {"id":"chatcmpl-1","object":"chat.completion.chunk","created":0,"model":"mock-model","choices":[{"index":0,"delta":{},"finish_reason":"stop"}]}

                    data: {"id":"chatcmpl-1","object":"chat.completion.chunk","created":0,"model":"mock-model","choices":[],"usage":%s}

                    data: [DONE]

                    """.formatted(text, usage.replace("\n", ""));
        }
    }
}
