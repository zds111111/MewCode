package com.mewcode.permission;

import com.mewcode.llm.ToolCall;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PermissionEngineTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void blacklistedCommandsAreDeniedEvenInBypassMode() throws Exception {
        PermissionEngine engine = engine("");

        for (String command : new String[] {
                "rm -rf /",
                "rm -fr ~",
                ":(){ :|:& };:",
                "dd if=/dev/zero of=/dev/sda"
        }) {
            assertEquals(
                    Decision.DENY,
                    engine.check(Mode.BYPASS, bash(command), false).decision(),
                    command);
        }
        assertEquals(Decision.ALLOW, engine.check(Mode.BYPASS, bash("git status"), false).decision());
    }

    @Test
    void sandboxResolvesSymlinksAndAllowsUncreatedDescendants() throws Exception {
        Path root = Files.createDirectory(temporaryDirectory.resolve("root"));
        Path outside = Files.createDirectory(temporaryDirectory.resolve("outside"));
        PermissionEngine engine = engine(root, "");

        assertEquals(Decision.ASK, engine.check(
                Mode.DEFAULT,
                file("write_file", "new/a/b.txt"),
                false).decision());
        assertEquals(Decision.DENY, engine.check(
                Mode.DEFAULT,
                file("read_file", outside.resolve("secret.txt").toString()),
                true).decision());
        assertEquals(Decision.DENY, engine.check(
                Mode.DEFAULT,
                file("read_file", "../outside/secret.txt"),
                true).decision());

        Path link = root.resolve("escape");
        try {
            Files.createSymbolicLink(link, outside);
            assertEquals(Decision.DENY, engine.check(
                    Mode.DEFAULT,
                    file("write_file", "escape/created.txt"),
                    false).decision());
        } catch (UnsupportedOperationException | IOException exception) {
            // 当前文件系统不支持符号链接时，其余围栏断言仍覆盖实际可运行平台。
        }
    }

    @Test
    void rulesSupportExactGlobRegexNotAndSameLayerDenyPriority() throws Exception {
        RuleSet exact = new RuleSet(
                java.util.List.of(Rule.parse("Bash(=git status)", true)),
                java.util.List.of());
        assertEquals(Decision.ALLOW, exact.match("Bash", "git status").orElseThrow());
        assertTrue(exact.match("Bash", "git push").isEmpty());
        assertTrue(Matchers.compile("git *", true).matches("git status"));
        assertTrue(Matchers.compile("src/**", false).matches("src/a/b.java"));
        assertFalse(Matchers.compile("src/**", false).matches("docs/x"));
        assertTrue(Matchers.compile("~^npm (install|test)$", true).matches("npm test"));
        assertFalse(Matchers.compile("!~^rm", true).matches("rm -rf ."));

        RuleSet conflict = new RuleSet(
                java.util.List.of(Rule.parse("Bash(git *)", true)),
                java.util.List.of(Rule.parse("Bash(git push)", false)));
        assertEquals(Decision.DENY, conflict.match("Bash", "git push").orElseThrow());
    }

    @Test
    void mcpToolRulesSupportServerScopedWildcardWithoutChangingBuiltInToolMatching() throws Exception {
        RuleSet rules = new RuleSet(
                java.util.List.of(Rule.parse("mcp__github__*", true)),
                java.util.List.of());

        assertEquals(Decision.ALLOW, rules.match("mcp__github__create_issue", "").orElseThrow());
        assertTrue(rules.match("mcp__filesystem__read_file", "").isEmpty());
        assertTrue(rules.match("Bash", "git status").isEmpty());
    }

    @Test
    void mcpWildcardRulesFlowThroughThePermissionEngine() throws Exception {
        Path root = Files.createDirectory(temporaryDirectory.resolve("mcp-root"));
        Path user = temporaryDirectory.resolve("mcp-user.yaml");
        Files.writeString(user, """
                permissions:
                  allow:
                    - "mcp__github__*"
                """);
        PermissionEngine allowed = PermissionEngine.create(root, user);
        ToolCall githubTool = new ToolCall("mcp", "mcp__github__create_issue", "{}");

        assertEquals(Decision.ALLOW, allowed.check(Mode.DEFAULT, githubTool, false).decision());
        assertEquals(Decision.ASK, PermissionEngine.create(root, temporaryDirectory.resolve("empty-user.yaml"))
                .check(Mode.DEFAULT, githubTool, false)
                .decision());
        assertEquals(Decision.ALLOW, PermissionEngine.create(root, temporaryDirectory.resolve("empty-user.yaml"))
                .check(Mode.DEFAULT, githubTool, true)
                .decision());
    }

    @Test
    void rulesAreResolvedFromNearestConfigurationLayer() throws Exception {
        Path root = Files.createDirectory(temporaryDirectory.resolve("root"));
        Path user = temporaryDirectory.resolve("user.yaml");
        Files.writeString(user, """
                permissions:
                  allow:
                    - "Bash(git *)"
                """);
        writeSettings(root.resolve(".mewcode/settings.yaml"), """
                permissions:
                  allow:
                    - "Bash(git push)"
                """);
        writeSettings(root.resolve(".mewcode/settings.local.yaml"), """
                permissions:
                  deny:
                    - "Bash(git push)"
                """);

        PermissionEngine engine = PermissionEngine.create(root, user);
        assertEquals(Decision.DENY, engine.check(Mode.DEFAULT, bash("git push"), false).decision());
        assertEquals(Decision.ALLOW, engine.check(Mode.DEFAULT, bash("git status"), false).decision());
    }

    @Test
    void modeFallbackAndSafeDefaultsFollowTheMatrix() throws Exception {
        PermissionEngine engine = engine("");
        assertEquals(Decision.ALLOW, engine.check(Mode.DEFAULT, file("read_file", "."), true).decision());
        assertEquals(Decision.ASK, engine.check(Mode.DEFAULT, file("write_file", "x.txt"), false).decision());
        assertEquals(Decision.ALLOW, engine.check(Mode.ACCEPT_EDITS, file("write_file", "x.txt"), false).decision());
        assertEquals(Decision.ASK, engine.check(Mode.ACCEPT_EDITS, bash("git status"), false).decision());
        assertEquals(Decision.ASK, engine.check(Mode.PLAN, file("write_file", "x.txt"), false).decision());
        assertEquals(Decision.ALLOW, engine.check(Mode.BYPASS, bash("git status"), false).decision());
        assertEquals(Decision.ASK, engine.check(
                Mode.DEFAULT,
                new ToolCall("unknown", "missing", "{}"),
                false).decision());
        assertEquals(Decision.DENY, engine.check(
                Mode.DEFAULT,
                new ToolCall("bad", "write_file", "not-json"),
                false).decision());
    }

    @Test
    void configurationFailureFallsBackAndPersistentAllowSurvivesReload() throws Exception {
        Path root = Files.createDirectory(temporaryDirectory.resolve("root"));
        Path user = temporaryDirectory.resolve("user.yaml");
        Files.writeString(user, "permissions: [");
        writeSettings(root.resolve(".mewcode/settings.yaml"), "defaultMode: acceptEdits\n");
        PermissionEngine engine = PermissionEngine.create(root, user);

        assertEquals(Mode.ACCEPT_EDITS, engine.startMode());
        ToolCall call = file("write_file", "src/Main.java");
        engine.persistLocalAllow(call);
        assertTrue(Files.readString(root.resolve(".mewcode/settings.local.yaml")).contains("Write(src/Main.java)"));

        PermissionEngine reloaded = PermissionEngine.create(root, user);
        assertEquals(Decision.ALLOW, reloaded.check(Mode.DEFAULT, call, false).decision());
    }

    @Test
    void invalidRulesAreReportedAndDoNotDiscardOtherRules() throws Exception {
        Path root = Files.createDirectory(temporaryDirectory.resolve("invalid-rules-root"));
        Path user = temporaryDirectory.resolve("invalid-rules-user.yaml");
        Files.writeString(user, """
                permissions:
                  allow:
                    - "Bash(~[invalid)"
                    - "Bash(=git status)"
                """);

        java.io.PrintStream previous = System.err;
        java.io.ByteArrayOutputStream captured = new java.io.ByteArrayOutputStream();
        try {
            System.setErr(new java.io.PrintStream(captured, true, java.nio.charset.StandardCharsets.UTF_8));
            PermissionEngine engine = PermissionEngine.create(root, user);
            assertEquals(Decision.ALLOW, engine.check(Mode.DEFAULT, bash("git status"), false).decision());
            assertEquals(Decision.ASK, engine.check(Mode.DEFAULT, bash("git status -s"), false).decision());
        } finally {
            System.setErr(previous);
        }
        assertTrue(captured.toString(java.nio.charset.StandardCharsets.UTF_8).contains("parse failed"));
    }

    private PermissionEngine engine(String localSettings) throws IOException {
        return engine(temporaryDirectory, localSettings);
    }

    private PermissionEngine engine(Path root, String localSettings) throws IOException {
        Path user = temporaryDirectory.resolve("user-" + System.nanoTime() + ".yaml");
        Files.writeString(user, "");
        if (!localSettings.isBlank()) {
            writeSettings(root.resolve(".mewcode/settings.local.yaml"), localSettings);
        }
        return PermissionEngine.create(root, user);
    }

    private static ToolCall bash(String command) {
        return new ToolCall("bash-call", "bash", "{\"command\":\"" + command.replace("\\", "\\\\")
                .replace("\"", "\\\"") + "\"}");
    }

    private static ToolCall file(String name, String path) {
        return new ToolCall("file-call", name, "{\"path\":\"" + path.replace("\\", "\\\\")
                .replace("\"", "\\\"") + "\"}");
    }

    private static void writeSettings(Path path, String content) throws IOException {
        Files.createDirectories(path.getParent());
        Files.writeString(path, content);
    }
}
