package com.mewcode.team.backend;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TmuxBackendTest {
    @Test
    void buildsACompleteTeamMemberCommandWithoutTheInitialPrompt() {
        SpawnRequest request = new SpawnRequest(
                "demo",
                "alice",
                "agent-123",
                "/worktree",
                "/session",
                "general-purpose",
                "model-x",
                "do not pass this through argv",
                true,
                null,
                null,
                null);

        List<String> command = TmuxBackend.buildSpawnCommand(request);

        assertEquals(List.of("tmux", "split-window", "-h", "-P"),
                command.subList(0, 4));
        String memberCommand = command.getLast();
        assertTrue(memberCommand.contains("'--agent-id' 'agent-123'"));
        assertTrue(memberCommand.contains("'--plan-mode'"));
        assertFalse(memberCommand.contains("do not pass this through argv"));
    }

    @Test
    void createsDetachedSessionWhenCalledOutsideTmux() {
        SpawnRequest request = new SpawnRequest(
                "demo", "alice", "agent-123", "/worktree", "/session", "", "", "", false,
                null, null, null);

        List<String> command = TmuxBackend.buildSpawnCommand(request, false);

        assertEquals(List.of("tmux", "new-session", "-d", "-P"),
                command.subList(0, 4));
    }
}
