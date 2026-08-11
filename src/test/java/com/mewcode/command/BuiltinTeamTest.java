package com.mewcode.command;

import com.mewcode.permission.Mode;
import com.mewcode.task.Manager;
import com.mewcode.team.TeamManager;
import com.mewcode.team.registry.AgentNameRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertTrue;

class BuiltinTeamTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void listsAndShowsTeamInformation() throws Exception {
        TeamManager manager = new TeamManager(
                temporaryDirectory.resolve("home"),
                temporaryDirectory.resolve("project"),
                null,
                new Manager(),
                new AgentNameRegistry());
        manager.create("demo", "协作测试");
        RecordingUi ui = new RecordingUi("list");

        BuiltinTeam.handle(ui, manager);
        assertTrue(ui.lines.getFirst().contains("demo"));

        ui.arguments = "info demo";
        BuiltinTeam.handle(ui, manager);
        assertTrue(ui.lines.stream().anyMatch(line -> line.contains("lead")));
    }

    private static final class RecordingUi implements Ui {
        private final List<String> lines = new ArrayList<>();
        private String arguments;

        private RecordingUi(String arguments) {
            this.arguments = arguments;
        }

        @Override public void println(String text) { lines.add(text); }
        @Override public void error(String text) { lines.add(text); }
        @Override public Mode mode() { return Mode.DEFAULT; }
        @Override public void setMode(Mode mode) { }
        @Override public void sendPreset(String displayLabel, String userMessage) { }
        @Override public void quit() { }
        @Override public void forceCompact() { }
        @Override public void openResumeMenu() { }
        @Override public void clearAndNewSession() { }
        @Override public long inputTokens() { return 0; }
        @Override public long outputTokens() { return 0; }
        @Override public int toolCount() { return 0; }
        @Override public int memoryCount() { return 0; }
        @Override public List<String> memoryFileNames() { return List.of(); }
        @Override public String modelName() { return ""; }
        @Override public String workingDirectory() { return ""; }
        @Override public String sessionId() { return ""; }
        @Override public String sessionPath() { return ""; }
        @Override public String commandArguments() { return arguments; }
    }
}
