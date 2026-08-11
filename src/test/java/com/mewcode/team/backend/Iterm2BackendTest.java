package com.mewcode.team.backend;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class Iterm2BackendTest {
    @Test
    void buildsShellSafeMemberCommand() {
        SpawnRequest request = new SpawnRequest(
                "demo",
                "alice",
                "agent-123",
                "/tmp/work tree",
                "/tmp/session",
                "general-purpose",
                "model-x",
                "not on argv",
                true,
                null,
                null,
                null);

        List<String> command = Iterm2Backend.buildSpawnCommand(request);

        assertEquals(List.of("it2", "split", "--new-pane", "--command"), command.subList(0, 4));
        assertTrue(command.getLast().contains("'mewcode'"));
        assertTrue(command.getLast().contains("'--agent-id' 'agent-123'"));
        assertTrue(command.getLast().contains("'/tmp/work tree'"));
        assertTrue(!command.getLast().contains("not on argv"));
    }

    @Test
    void sendsWakeAndKillCommandsToTheExpectedPane() throws Exception {
        AtomicReference<List<String>> captured = new AtomicReference<>();
        Iterm2Backend backend = new Iterm2Backend(command -> {
            captured.set(command);
            return new Iterm2Backend.CommandOutput(0, "", "");
        });

        backend.wake("pane-1", "agent-1");
        assertEquals(List.of("it2", "send-text", "--pane", "pane-1", ""), captured.get());

        backend.kill("pane-1", "agent-1");
        assertEquals(List.of("it2", "close-pane", "--pane", "pane-1"), captured.get());
    }
}
