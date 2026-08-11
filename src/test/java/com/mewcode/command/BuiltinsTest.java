package com.mewcode.command;

import com.mewcode.permission.Mode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuiltinsTest {
    @Test
    void registersAllBuiltinsAndHelpListsThem() throws Exception {
        CommandRegistry registry = new CommandRegistry();
        Builtins.registerAll(registry);
        RecordingUi ui = new RecordingUi();

        registry.lookup("help").orElseThrow().handler().handle(ui);

        assertEquals(15, registry.visible().size());
        assertEquals(List.of(
                "clear", "compact", "do", "exit", "help", "hooks", "memory",
                "permission", "plan", "resume", "review", "session", "skills", "status", "worktree"),
                registry.visible().stream().map(Command::name).toList());
        assertEquals(15, ui.lines.size());
        assertTrue(ui.lines.getFirst().contains("/clear"));
        assertTrue(ui.lines.getLast().contains("/worktree"));
        assertTrue(ui.lines.stream().noneMatch(line -> line.contains("%-")));
    }

    @Test
    void localAndPromptCommandsUseTheUiContract() throws Exception {
        CommandRegistry registry = new CommandRegistry();
        Builtins.registerAll(registry);
        RecordingUi ui = new RecordingUi();

        registry.lookup("status").orElseThrow().handler().handle(ui);
        registry.lookup("memory").orElseThrow().handler().handle(ui);
        registry.lookup("do").orElseThrow().handler().handle(ui);
        registry.lookup("review").orElseThrow().handler().handle(ui);

        assertEquals(List.of(
                "Mode:      plan",
                "Tokens:    ↑12 ↓3",
                "Tools:     6",
                "Memories:  2",
                "Model:     test-model",
                "Directory: C:\\workspace",
                "project.md",
                "user.md"), ui.lines.subList(0, 8));
        assertEquals(Mode.DEFAULT, ui.mode);
        assertEquals(List.of("/do", "/review"), ui.presetLabels);
        assertEquals(2, ui.presetMessages.size());
    }

    private static final class RecordingUi implements Ui {
        private final List<String> lines = new ArrayList<>();
        private final List<String> presetLabels = new ArrayList<>();
        private final List<String> presetMessages = new ArrayList<>();
        private Mode mode = Mode.PLAN;

        @Override public void println(String text) { lines.add(text); }
        @Override public void error(String text) { lines.add(text); }
        @Override public Mode mode() { return mode; }
        @Override public void setMode(Mode mode) { this.mode = mode; }
        @Override public void sendPreset(String displayLabel, String userMessage) {
            presetLabels.add(displayLabel);
            presetMessages.add(userMessage);
        }
        @Override public void quit() { }
        @Override public void forceCompact() { }
        @Override public void openResumeMenu() { }
        @Override public void clearAndNewSession() { }
        @Override public long inputTokens() { return 12; }
        @Override public long outputTokens() { return 3; }
        @Override public int toolCount() { return 6; }
        @Override public int memoryCount() { return 2; }
        @Override public List<String> memoryFileNames() { return List.of("project.md", "user.md"); }
        @Override public String modelName() { return "test-model"; }
        @Override public String workingDirectory() { return "C:\\workspace"; }
        @Override public String sessionId() { return "session"; }
        @Override public String sessionPath() { return "path"; }
    }
}
