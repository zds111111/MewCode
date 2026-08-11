package com.mewcode.skill;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkillInstallerTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void parsesSupportedSkillUrls() {
        SkillInstaller installer = new SkillInstaller();

        assertEquals(
                new SkillSource("owner", "repo", "", "skills/demo"),
                installer.parseSkillURL("https://skills.sh/owner/repo/skills/demo"));
        assertEquals(
                new SkillSource("owner", "repo", "main", "skills/demo"),
                installer.parseSkillURL("https://github.com/owner/repo/tree/main/skills/demo"));
        assertEquals(
                new SkillSource("owner", "repo", "main", "skills/demo/SKILL.md"),
                installer.parseSkillURL("https://raw.githubusercontent.com/owner/repo/main/skills/demo/SKILL.md"));
        assertThrows(IllegalArgumentException.class, () -> installer.parseSkillURL("https://example.com/demo"));
    }

    @Test
    void installsDirectoryFromContentsApiAndRejectsMissingSkillFile() throws Exception {
        try (FixtureServer server = new FixtureServer()) {
            SkillInstaller installer = new SkillInstaller(
                    HttpClient.newHttpClient(),
                    server.baseUri());
            Path installRoot = temporaryDirectory.resolve("skills");

            InstallReport report = installer.install(
                    new SkillSource("owner", "repo", "main", "skills/demo"),
                    installRoot);

            assertEquals("demo", report.skillName());
            assertEquals(3, report.fileCount());
            assertEquals("demo body", Files.readString(report.installDirectory().resolve("SKILL.md")));
            assertEquals("reference body", Files.readString(report.installDirectory().resolve("reference.md")));
            assertEquals(0, Files.size(report.installDirectory().resolve("empty.txt")));

            IOException missing = assertThrows(IOException.class, () -> installer.install(
                    new SkillSource("owner", "repo", "main", "skills/missing"),
                    installRoot));
            assertTrue(missing.getMessage().contains("SKILL.md"));
            assertFalse(Files.exists(installRoot.resolve("missing")));
            assertTrue(Files.list(installRoot).noneMatch(path -> path.getFileName().toString().startsWith(".staging-")));
        }
    }

    private static final class FixtureServer implements AutoCloseable {
        private final HttpServer server;
        private final URI baseUri;

        private FixtureServer() throws IOException {
            server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            server.createContext("/", this::respond);
            server.start();
            baseUri = URI.create("http://127.0.0.1:%d/".formatted(server.getAddress().getPort()));
        }

        private URI baseUri() {
            return baseUri;
        }

        private void respond(HttpExchange exchange) throws IOException {
            String path = exchange.getRequestURI().getPath();
            String body;
            if (path.equals("/repos/owner/repo/contents/skills/demo")) {
                body = """
                        [
                          {"type":"file","path":"skills/demo/SKILL.md"},
                          {"type":"file","path":"skills/demo/reference.md"},
                          {"type":"file","path":"skills/demo/empty.txt"}
                        ]
                        """;
            } else if (path.equals("/repos/owner/repo/contents/skills/missing")) {
                body = """
                        [{"type":"file","path":"skills/missing/reference.md"}]
                        """;
            } else if (path.equals("/repos/owner/repo/contents/skills/demo/SKILL.md")) {
                body = file("skills/demo/SKILL.md", "demo body");
            } else if (path.equals("/repos/owner/repo/contents/skills/demo/reference.md")
                    || path.equals("/repos/owner/repo/contents/skills/missing/reference.md")) {
                body = file("skills/demo/reference.md", "reference body");
            } else if (path.equals("/repos/owner/repo/contents/skills/demo/empty.txt")) {
                body = """
                        {"type":"file","path":"skills/demo/empty.txt","size":0,"encoding":"base64","content":""}
                        """;
            } else {
                write(exchange, 404, "{\"message\":\"not found\"}");
                return;
            }
            write(exchange, 200, body);
        }

        private static String file(String path, String content) {
            return """
                    {"type":"file","path":"%s","encoding":"base64","content":"%s"}
                    """.formatted(path, Base64.getEncoder().encodeToString(content.getBytes(StandardCharsets.UTF_8)));
        }

        private static void write(HttpExchange exchange, int status, String body) throws IOException {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            exchange.getResponseBody().write(bytes);
            exchange.close();
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }
}
