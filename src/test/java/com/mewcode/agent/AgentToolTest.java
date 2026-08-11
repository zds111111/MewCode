package com.mewcode.agent;

import com.mewcode.permission.Mode;
import com.mewcode.subagent.Definition;
import com.mewcode.subagent.Source;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentToolTest {
    @Test
    void exposesPerInvocationIsolationInSchema() {
        AgentTool tool = new AgentTool(new com.mewcode.subagent.Catalog(), null, null, true, null);

        @SuppressWarnings("unchecked")
        Map<String, Object> properties = (Map<String, Object>) tool.schema().get("properties");
        @SuppressWarnings("unchecked")
        Map<String, Object> isolation = (Map<String, Object>) properties.get("isolation");

        assertEquals("string", isolation.get("type"));
        assertEquals(List.of("inherit", "none", "worktree"), isolation.get("enum"));
    }

    @Test
    void invocationCanOverrideDefinitionIsolation() {
        Definition shared = definition("");
        Definition isolated = definition("worktree");

        assertFalse(AgentTool.usesWorktreeIsolation(shared, ""));
        assertTrue(AgentTool.usesWorktreeIsolation(isolated, "inherit"));
        assertTrue(AgentTool.usesWorktreeIsolation(shared, "worktree"));
        assertFalse(AgentTool.usesWorktreeIsolation(isolated, "none"));
        assertThrows(IllegalArgumentException.class,
                () -> AgentTool.usesWorktreeIsolation(shared, "container"));
    }

    private static Definition definition(String isolation) {
        return new Definition(
                "test",
                "test agent",
                List.of(),
                List.of(),
                "inherit",
                10,
                Mode.DEFAULT,
                false,
                false,
                "",
                "",
                Source.PROJECT,
                isolation);
    }
}
