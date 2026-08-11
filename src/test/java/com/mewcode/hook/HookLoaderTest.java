package com.mewcode.hook;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HookLoaderTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void loadsValidProjectRulesAndSkipsInvalidRulesWithoutStopping() throws Exception {
        Path project = temporaryDirectory.resolve("project");
        Path config = project.resolve(".mewcode").resolve("hooks.yaml");
        Files.createDirectories(config.getParent());
        Files.writeString(config, """
                hooks:
                  - name: block-write
                    event: PreToolUse
                    if:
                      all_of:
                        - field: tool_name
                          match: { type: exact, value: write_file }
                    action:
                      type: shell
                      command: "echo blocked"
                  - name: bad-async
                    event: PreToolUse
                    async: true
                    action:
                      type: shell
                      command: "echo ignored"
                  - name: invalid-event
                    event: MissingEvent
                    action:
                      type: prompt
                      text: ignored
                """);

        ByteArrayOutputStream errors = new ByteArrayOutputStream();
        HookEngine engine = withCapturedErr(errors, () -> HookLoader.load(project, temporaryDirectory.resolve("user.yaml")));

        assertEquals(1, engine.rules().size());
        assertEquals("block-write", engine.rules().getFirst().name());
        assertTrue(errors.toString(StandardCharsets.UTF_8).contains("async not allowed for blocking events"));
        assertTrue(errors.toString(StandardCharsets.UTF_8).contains("unknown event"));
    }

    @Test
    void projectRuleWinsWhenUserRuleUsesTheSameName() throws Exception {
        Path project = temporaryDirectory.resolve("project");
        Path projectConfig = project.resolve(".mewcode").resolve("hooks.yaml");
        Path userConfig = temporaryDirectory.resolve("user").resolve("hooks.yaml");
        Files.createDirectories(projectConfig.getParent());
        Files.createDirectories(userConfig.getParent());
        Files.writeString(projectConfig, """
                hooks:
                  - name: shared
                    event: SessionStart
                    action: { type: prompt, text: project }
                """);
        Files.writeString(userConfig, """
                hooks:
                  - name: shared
                    event: SessionStart
                    action: { type: prompt, text: user }
                  - name: user-only
                    event: SessionEnd
                    action: { type: prompt, text: user }
                """);

        HookEngine engine = HookLoader.load(project, userConfig);

        assertEquals(2, engine.rules().size());
        assertEquals("project", ((Action.Prompt) engine.rules().getFirst().action()).text());
        assertEquals(2, engine.sources().size());
    }

    @Test
    void compiledRegexConditionBlocksTheSamePayloadUsedByTheTui() throws Exception {
        Path project = temporaryDirectory.resolve("project");
        Path config = project.resolve(".mewcode").resolve("hooks.yaml");
        Files.createDirectories(config.getParent());
        Files.writeString(config, """
                hooks:
                  - name: block-delete
                    event: UserPromptSubmit
                    if:
                      all_of:
                        - field: prompt
                          match: { type: regex, value: "(?i)delete" }
                    action:
                      type: shell
                      command: "%s"
                """.formatted(blockCommand()));

        HookEngine engine = HookLoader.load(project, temporaryDirectory.resolve("user.yaml"));
        DispatchResult result = engine.dispatch(
                Event.USER_PROMPT_SUBMIT,
                new Payload(Map.of("prompt", "please delete that file")));

        assertTrue(result.blocked());
        assertEquals("block-delete", result.blockingHookName());
    }

    private static <T> T withCapturedErr(ByteArrayOutputStream bytes, ThrowingSupplier<T> action) throws Exception {
        PrintStream previous = System.err;
        try {
            System.setErr(new PrintStream(bytes, true, StandardCharsets.UTF_8));
            return action.get();
        } finally {
            System.setErr(previous);
        }
    }

    @FunctionalInterface
    private interface ThrowingSupplier<T> {
        T get() throws Exception;
    }

    private static String blockCommand() {
        return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win")
                ? "echo blocked 1>&2 & exit /b 2"
                : "echo blocked >&2; exit 2";
    }
}
