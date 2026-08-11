package com.mewcode.command;

import com.mewcode.permission.Mode;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CommandRegistryTest {
    @Test
    void rejectsDuplicateNamesAndAliases() {
        CommandRegistry registry = new CommandRegistry();
        registry.register(command("help", List.of("h"), false));

        IllegalStateException duplicateName = assertThrows(
                IllegalStateException.class,
                () -> registry.register(command("help", List.of(), false)));
        IllegalStateException duplicateAlias = assertThrows(
                IllegalStateException.class,
                () -> registry.register(command("status", List.of("h"), false)));

        assertTrue(duplicateName.getMessage().contains("help"));
        assertTrue(duplicateAlias.getMessage().contains("h"));
    }

    @Test
    void looksUpNamesAndAliasesCaseInsensitively() {
        CommandRegistry registry = new CommandRegistry();
        registry.register(command("help", List.of("h"), false));

        assertEquals("help", registry.lookup("HeLp").orElseThrow().name());
        assertEquals("help", registry.lookup("H").orElseThrow().name());
    }

    @Test
    void exposesSortedVisibleCommandsAndMatchesOnlyNames() {
        CommandRegistry registry = new CommandRegistry();
        registry.register(command("status", List.of("s"), false));
        registry.register(command("session", List.of(), false));
        registry.register(command("secret", List.of(), true));

        assertEquals(List.of("session", "status"),
                registry.visible().stream().map(Command::name).toList());
        assertEquals(List.of("session", "status"),
                registry.prefixMatch("/s").stream().map(Command::name).toList());
        assertEquals(List.of(), registry.prefixMatch("/h"));
    }

    private static Command command(String name, List<String> aliases, boolean hidden) {
        return new Command(name, aliases, "description", Kind.LOCAL, hidden, ui -> {
        });
    }

    private static final class UnusedUi implements Ui {
        @Override public void println(String text) { }
        @Override public void error(String text) { }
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
    }
}
