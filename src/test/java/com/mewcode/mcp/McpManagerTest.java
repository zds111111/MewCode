package com.mewcode.mcp;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.JsonNode;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolExecutionResult;
import io.modelcontextprotocol.spec.McpSchema;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Path;
import java.time.Duration;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpManagerTest {
    private static final ObjectMapper JSON = new ObjectMapper();

    @Test
    void failedServerIsIsolatedAndSuccessfulToolsAreRegistered() {
        AtomicBoolean closed = new AtomicBoolean();
        McpManager manager = McpManager.start(
                config(Map.of(
                        "broken", stdio("broken"),
                        "good", stdio("good"))),
                "test",
                (name, config, version) -> {
                    if ("broken".equals(name)) {
                        throw new IllegalStateException("无法启动");
                    }
                    return new McpSessionFactory.ConnectedServer(
                            session(closed),
                            List.of(tool("ping"), tool("echo")));
                },
                Duration.ofMillis(200),
                Duration.ofMillis(200));

        assertEquals(List.of("mcp__good__echo", "mcp__good__ping"),
                manager.tools().stream().map(Tool::name).toList());
        manager.close();
        assertTrue(closed.get());
    }

    @Test
    @Timeout(2)
    void connectionTimeoutDoesNotBlockStartup() {
        long startedAt = System.nanoTime();
        McpManager manager = McpManager.start(
                config(Map.of("slow", stdio("slow"))),
                "test",
                (name, config, version) -> {
                    Thread.sleep(1_000);
                    return new McpSessionFactory.ConnectedServer(session(new AtomicBoolean()), List.of(tool("late")));
                },
                Duration.ofMillis(50),
                Duration.ofMillis(50));

        long elapsedMillis = Duration.ofNanos(System.nanoTime() - startedAt).toMillis();
        assertTrue(elapsedMillis < 500, "启动超时未生效：" + elapsedMillis + "ms");
        assertTrue(manager.tools().isEmpty());
        manager.close();
    }

    @Test
    @Timeout(2)
    void closeReturnsAfterTimeoutWhenSessionBlocks() {
        McpSession blocking = new McpSession() {
            @Override
            public McpSchema.CallToolResult callTool(String name, Map<String, Object> arguments) {
                return McpSchema.CallToolResult.builder().build();
            }

            @Override
            public void close() {
                long deadline = System.nanoTime() + Duration.ofSeconds(1).toNanos();
                while (System.nanoTime() < deadline) {
                    try {
                        Thread.sleep(20);
                    } catch (InterruptedException ignored) {
                        // 模拟不响应中断的异常远端关闭。
                    }
                }
            }
        };
        McpManager manager = McpManager.start(
                config(Map.of("good", stdio("good"))),
                "test",
                (name, config, version) -> new McpSessionFactory.ConnectedServer(blocking, List.of(tool("echo"))),
                Duration.ofMillis(100),
                Duration.ofMillis(50));

        long startedAt = System.nanoTime();
        manager.close();
        assertTrue(Duration.ofNanos(System.nanoTime() - startedAt).toMillis() < 500);
        assertFalse(manager.tools().isEmpty());
    }

    @Test
    @Timeout(10)
    void stdioServerCompletesHandshakeListsToolsAndReceivesEnvironment() throws Exception {
        String javaCommand = Path.of(
                System.getProperty("java.home"),
                "bin",
                System.getProperty("os.name", "").toLowerCase().contains("win") ? "java.exe" : "java")
                .toString();
        McpConfig config = config(Map.of(
                "fixture",
                new ServerConfig(
                        TransportType.STDIO,
                        javaCommand,
                        List.of("-cp", System.getProperty("java.class.path"), FixtureMcpServer.class.getName()),
                        Map.of("MCP_FIXTURE_TOKEN", "injected"),
                        null,
                        Map.of())));

        McpManager manager = McpManager.start(config, "test");
        try {
            Tool tool = manager.tools().stream()
                    .filter(candidate -> candidate.name().equals("mcp__fixture__echo"))
                    .findFirst()
                    .orElseThrow();

            ToolExecutionResult result = tool.execute(JSON.readTree("{\"message\":\"hello\"}"));

            assertFalse(result.isError(), result.content());
            assertEquals("hello:injected", result.content());
        } finally {
            manager.close();
        }
    }

    @Test
    @Timeout(10)
    void httpServerCompletesHandshakeListsToolsAndReceivesHeadersOnEveryRequest() throws Exception {
        AtomicInteger requests = new AtomicInteger();
        AtomicBoolean everyRequestHasAuthorization = new AtomicBoolean(true);
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/mcp", exchange -> respondHttpMcp(exchange, requests, everyRequestHasAuthorization));
        server.start();

        McpManager manager = McpManager.start(config(Map.of(
                "http",
                new ServerConfig(
                        TransportType.HTTP,
                        null,
                        List.of(),
                        Map.of(),
                        "http://127.0.0.1:%d/mcp".formatted(server.getAddress().getPort()),
                        Map.of("Authorization", "Bearer test-token")))), "test");
        try {
            Tool tool = manager.tools().stream()
                    .filter(candidate -> candidate.name().equals("mcp__http__echo"))
                    .findFirst()
                    .orElseThrow();
            ToolExecutionResult result = tool.execute(JSON.readTree("{\"message\":\"hello\"}"));

            assertFalse(result.isError(), result.content());
            assertEquals("http:hello", result.content());
            assertTrue(requests.get() >= 3);
            assertTrue(everyRequestHasAuthorization.get());
        } finally {
            manager.close();
            server.stop(0);
        }
    }

    private static void respondHttpMcp(
            HttpExchange exchange,
            AtomicInteger requests,
            AtomicBoolean everyRequestHasAuthorization) throws IOException {
        requests.incrementAndGet();
        everyRequestHasAuthorization.compareAndSet(
                true,
                "Bearer test-token".equals(exchange.getRequestHeaders().getFirst("Authorization")));
        if (!"POST".equals(exchange.getRequestMethod())) {
            exchange.sendResponseHeaders(405, -1);
            return;
        }

        JsonNode request = JSON.readTree(exchange.getRequestBody());
        if (request == null || !request.has("id")) {
            exchange.sendResponseHeaders(202, -1);
            return;
        }
        String method = request.path("method").asText();
        com.fasterxml.jackson.databind.node.ObjectNode response = JSON.createObjectNode();
        response.put("jsonrpc", "2.0");
        response.set("id", request.get("id"));
        com.fasterxml.jackson.databind.node.ObjectNode result = response.putObject("result");
        switch (method) {
            case "initialize" -> {
                result.put("protocolVersion", request.path("params").path("protocolVersion").asText());
                result.putObject("capabilities").putObject("tools");
                result.putObject("serverInfo").put("name", "http-fixture").put("version", "1.0");
            }
            case "tools/list" -> {
                com.fasterxml.jackson.databind.node.ObjectNode tool = result.putArray("tools").addObject();
                tool.put("name", "echo");
                tool.put("description", "HTTP echo");
                tool.putObject("inputSchema").put("type", "object");
            }
            case "tools/call" -> result.putArray("content").addObject()
                    .put("type", "text")
                    .put("text", "http:" + request.path("params").path("arguments").path("message").asText());
            default -> result.putArray("content");
        }
        byte[] bytes = JSON.writeValueAsBytes(response);
        exchange.getResponseHeaders().set("Content-Type", "application/json");
        exchange.getResponseHeaders().set("Mcp-Session-Id", "fixture-session");
        exchange.sendResponseHeaders(200, bytes.length);
        exchange.getResponseBody().write(bytes);
        exchange.close();
    }

    private static McpConfig config(Map<String, ServerConfig> servers) {
        return new McpConfig(servers);
    }

    private static ServerConfig stdio(String command) {
        return new ServerConfig(TransportType.STDIO, command, List.of(), Map.of(), null, Map.of());
    }

    private static McpSchema.Tool tool(String name) {
        return McpSchema.Tool.builder(name)
                .description(name)
                .inputSchema(Map.of("type", "object"))
                .build();
    }

    private static McpSession session(AtomicBoolean closed) {
        return new McpSession() {
            @Override
            public McpSchema.CallToolResult callTool(String name, Map<String, Object> arguments) {
                return McpSchema.CallToolResult.builder().addTextContent("ok").build();
            }

            @Override
            public void close() {
                closed.set(true);
            }
        };
    }
}
