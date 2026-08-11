package com.mewcode.team.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.task.Manager;
import com.mewcode.team.TeamManager;
import com.mewcode.team.registry.AgentNameRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TeamToolsTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void createsAndForceDeletesATeam() throws Exception {
        TeamManager manager = new TeamManager(
                temporaryDirectory.resolve("home"),
                temporaryDirectory.resolve("project"),
                null,
                new Manager(),
                new AgentNameRegistry());
        ObjectMapper json = new ObjectMapper();

        var created = new TeamCreateTool(manager).execute(json.readTree("""
                {"teamName":"demo team","description":"test"}"""));
        assertFalse(created.isError());
        assertTrue(created.content().contains("\"backend\""));
        assertTrue(manager.get("demo-team").isPresent());

        var deleted = new TeamDeleteTool(manager).execute(json.readTree("""
                {"teamName":"demo team","force":true}"""));
        assertFalse(deleted.isError());
        assertTrue(deleted.content().contains("\"deleted\":true"));
        assertTrue(manager.list().isEmpty());
    }
}
