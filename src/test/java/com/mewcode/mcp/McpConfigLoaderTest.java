package com.mewcode.mcp;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class McpConfigLoaderTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void mergesByServerAndProjectCompletelyOverridesUser() throws Exception {
        Path root = Files.createDirectory(temporaryDirectory.resolve("project"));
        Path user = temporaryDirectory.resolve("user.yaml");
        Files.writeString(user, """
                mcp_servers:
                  shared:
                    type: stdio
                    command: user-command
                    args: ["user"]
                  user-only:
                    type: http
                    url: "http://user.test/mcp"
                """);
        Files.writeString(root.resolve(".mewcode.yaml"), """
                mcp_servers:
                  shared:
                    type: stdio
                    command: project-command
                    env:
                      TOKEN: "${TOKEN}"
                  project-only:
                    type: http
                    url: "http://project.test/mcp"
                """);

        McpConfig config = McpConfigLoader.loadConfig(root, user, name -> "TOKEN".equals(name) ? "expanded" : null);

        assertEquals(3, config.servers().size());
        ServerConfig shared = config.servers().get("shared");
        assertEquals(TransportType.STDIO, shared.type());
        assertEquals("project-command", shared.command());
        assertEquals(java.util.List.of(), shared.args());
        assertEquals("expanded", shared.env().get("TOKEN"));
        assertTrue(config.servers().containsKey("user-only"));
        assertTrue(config.servers().containsKey("project-only"));
    }

    @Test
    void degradesForMissingAndInvalidYamlWithoutDroppingOtherLayer() throws Exception {
        Path root = Files.createDirectory(temporaryDirectory.resolve("project"));
        Path user = temporaryDirectory.resolve("user.yaml");
        Files.writeString(user, "mcp_servers: [");
        Files.writeString(root.resolve(".mewcode.yaml"), """
                mcp_servers:
                  valid:
                    type: stdio
                    command: echo
                """);

        String warnings = captureErr(() -> {
            McpConfig config = McpConfigLoader.loadConfig(root, user, ignored -> null);
            assertEquals(1, config.servers().size());
            assertTrue(config.servers().containsKey("valid"));
        });

        assertTrue(warnings.contains("[mcp] warn:"));
        assertFalse(McpConfigLoader.loadConfig(root, temporaryDirectory.resolve("missing.yaml"), ignored -> null)
                .servers()
                .isEmpty());
    }

    @Test
    void validatesServersAndOnlyExpandsEnvAndHeaders() throws Exception {
        Path root = Files.createDirectory(temporaryDirectory.resolve("project"));
        Path user = temporaryDirectory.resolve("user.yaml");
        Files.writeString(user, """
                mcp_servers:
                  no-type:
                    command: echo
                  no-command:
                    type: stdio
                  no-url:
                    type: http
                  valid:
                    type: stdio
                    command: "${COMMAND}"
                    args: ["${ARG}"]
                    env:
                      KNOWN: "${KNOWN}"
                      UNKNOWN: "${UNKNOWN}"
                  http:
                    type: http
                    url: "http://example.test/mcp"
                    headers:
                      Authorization: "Bearer ${KNOWN}"
                """);

        String warnings = captureErr(() -> {
            McpConfig config = McpConfigLoader.loadConfig(root, user, name -> "KNOWN".equals(name) ? "value" : null);

            assertEquals(2, config.servers().size());
            assertEquals("${COMMAND}", config.servers().get("valid").command());
            assertEquals(java.util.List.of("${ARG}"), config.servers().get("valid").args());
            assertEquals("value", config.servers().get("valid").env().get("KNOWN"));
            assertEquals("", config.servers().get("valid").env().get("UNKNOWN"));
            assertEquals("Bearer value", config.servers().get("http").headers().get("Authorization"));
        });

        assertTrue(warnings.contains("未定义环境变量 ${UNKNOWN}"));
        assertTrue(warnings.contains("no-type"));
        assertTrue(warnings.contains("no-command"));
        assertTrue(warnings.contains("no-url"));
    }

    private static String captureErr(ThrowingRunnable runnable) throws Exception {
        PrintStream original = System.err;
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        try (PrintStream replacement = new PrintStream(output, true, StandardCharsets.UTF_8)) {
            System.setErr(replacement);
            runnable.run();
        } finally {
            System.setErr(original);
        }
        return output.toString(StandardCharsets.UTF_8);
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
