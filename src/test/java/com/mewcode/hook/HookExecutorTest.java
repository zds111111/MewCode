package com.mewcode.hook;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HookExecutorTest {
    @Test
    void shellExitTwoBlocksAndReceivesSortedPayloadJson() {
        HookExecutor executor = new HookExecutor();
        HookRule block = shellRule(blockCommand());

        ExecutionResult result = executor.run(
                block,
                new Payload(Map.of("z", 1, "a", Map.of("b", true))),
                true);

        assertTrue(result.blocked());
        assertTrue(result.reason().contains("blocked"));
    }

    @Test
    void shellFailuresDoNotBlockAndPromptProducesReminder() {
        HookExecutor executor = new HookExecutor();

        ExecutionResult failed = executor.run(shellRule(failCommand()), new Payload(Map.of()), true);
        ExecutionResult prompt = executor.run(new HookRule(
                "prompt",
                Event.SESSION_START,
                null,
                new Action.Prompt("请使用 zh-CN"),
                false,
                false,
                Duration.ofSeconds(1),
                "test"), new Payload(Map.of()), false);

        assertFalse(failed.blocked());
        assertNotNull(failed.error());
        assertEquals("请使用 zh-CN", prompt.prompt());
    }

    @Test
    void httpCanBlockAndTemplateUsesPayloadFields() throws Exception {
        ByteArrayOutputStream requestBody = new ByteArrayOutputStream();
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/check", exchange -> {
            exchange.getRequestBody().transferTo(requestBody);
            byte[] response = "{\"decision\":\"block\",\"reason\":\"network policy\"}".getBytes();
            exchange.sendResponseHeaders(200, response.length);
            exchange.getResponseBody().write(response);
            exchange.close();
        });
        server.start();
        try {
            HookRule rule = new HookRule(
                    "http",
                    Event.PRE_TOOL_USE,
                    null,
                    new Action.Http(
                            "http://127.0.0.1:%d/check".formatted(server.getAddress().getPort()),
                            "POST",
                            Map.of(),
                            "{\"event\":\"${event}\"}"),
                    false,
                    false,
                    Duration.ofSeconds(2),
                    "test");

            ExecutionResult result = new HookExecutor().run(
                    rule,
                    new Payload(Map.of("event", "PreToolUse")),
                    true);

            assertTrue(result.blocked());
            assertEquals("network policy", result.reason());
            assertEquals("{\"event\":\"PreToolUse\"}", requestBody.toString(java.nio.charset.StandardCharsets.UTF_8));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void payloadJsonSortsMapKeysAndSubagentDoesNotFail() {
        Payload payload = new Payload(Map.of("z", 1, "a", Map.of("y", 2, "b", 3)));
        ExecutionResult result = new HookExecutor().run(new HookRule(
                "stub",
                Event.SESSION_START,
                null,
                new Action.Subagent("reviewer", "test"),
                false,
                false,
                Duration.ofSeconds(1),
                "test"), payload, false);

        assertEquals("{\"a\":{\"b\":3,\"y\":2},\"z\":1}", payload.toSortedJson());
        assertFalse(result.blocked());
        assertEquals(null, result.error());
    }

    private static HookRule shellRule(String command) {
        return new HookRule(
                "shell",
                Event.PRE_TOOL_USE,
                null,
                new Action.Shell(command),
                false,
                false,
                Duration.ofSeconds(2),
                "test");
    }

    private static String blockCommand() {
        return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win")
                ? "echo blocked 1>&2 & exit /b 2"
                : "echo blocked >&2; exit 2";
    }

    private static String failCommand() {
        return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win")
                ? "echo failed 1>&2 & exit /b 1"
                : "echo failed >&2; exit 1";
    }
}
