package com.mewcode.tool;

import com.mewcode.subagent.Source;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class FilterTest {
    @Test
    void appliesGlobalBackgroundBlacklistAndWhitelistRulesInOrder() {
        List<String> result = Filter.applyAgentToolFilter(new Filter.Params(
                List.of("Agent", "TaskList", "read_file", "write_file", "bash", "mcp__git", "grep"),
                Source.PROJECT,
                true,
                List.of("read_file", "mcp__git", "grep"),
                List.of("grep"),
                false));

        assertEquals(List.of("read_file", "mcp__git"), result);
    }

    @Test
    void keepsNormalBuiltinToolsWhenNoRoleRestrictionExists() {
        assertEquals(List.of("read_file", "bash"), Filter.applyAgentToolFilter(new Filter.Params(
                List.of("Agent", "read_file", "bash"), Source.BUILTIN, false, List.of(), List.of(), false)));
    }

    @Test
    void exposesCollaborationToolsOnlyToTeammates() {
        List<String> all = List.of(
                "Agent", "TaskCreate", "TaskGet", "TaskList", "TaskUpdate", "SendMessage", "read_file");

        assertEquals(List.of("read_file"), Filter.applyAgentToolFilter(new Filter.Params(
                all, Source.BUILTIN, false, List.of(), List.of(), false)));
        assertEquals(List.of(
                "TaskCreate", "TaskGet", "TaskList", "TaskUpdate", "SendMessage", "read_file"),
                Filter.applyAgentToolFilter(new Filter.Params(
                        all, Source.BUILTIN, false, List.of(), List.of(), true)));
    }
}
