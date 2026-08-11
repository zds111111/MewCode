package com.mewcode.cli;

import com.mewcode.agent.AgentEvent;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TeamMemberRunnerTest {
    @Test
    void parsesTeamMemberArguments() {
        var arguments = TeamMemberRunner.parse(new String[] {
                "--team-member",
                "--team", "demo",
                "--member", "alice",
                "--agent-id", "agent-1",
                "--session-dir", "C:\\tmp\\session",
                "--worktree", "C:\\tmp\\worktree",
                "--agent-type", "general-purpose",
                "--model", "test-model",
                "--plan-mode"
        }).orElseThrow();

        assertEquals("demo", arguments.teamName());
        assertEquals("alice", arguments.memberName());
        assertTrue(arguments.planMode());
    }

    @Test
    void ignoresRegularApplicationArguments() {
        assertTrue(TeamMemberRunner.parse(new String[] {"--version"}).isEmpty());
    }

    @Test
    void rejectsIncompleteTeamMemberArguments() {
        assertThrows(IllegalArgumentException.class,
                () -> TeamMemberRunner.parse(new String[] {"--team-member", "--team", "demo"}));
    }

    @Test
    void formatsPublicDecisionEventsForThePaneLog() {
        assertEquals(
                "[decision] 调用工具 weather、todo",
                TeamMemberRunner.formatEvent(new AgentEvent.Decision(
                        AgentEvent.DecisionKind.TOOL_CALLS,
                        List.of("weather", "todo"))));
        assertEquals(
                "[decision] 直接回复",
                TeamMemberRunner.formatEvent(new AgentEvent.Decision(
                        AgentEvent.DecisionKind.FINAL_RESPONSE,
                        List.of())));
    }
}
