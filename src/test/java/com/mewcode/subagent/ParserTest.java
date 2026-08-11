package com.mewcode.subagent;

import com.mewcode.permission.Mode;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ParserTest {
    @Test
    void keepsProviderNativeModelIdAndParsesRoleOptions() {
        Definition definition = Parser.parseDefinition("""
                ---
                name: Review_Java
                description: Review Java changes
                tools: [read_file, grep]
                disallowedTools: [bash]
                model: claude-3-5-haiku-latest
                maxTurns: 8
                permissionMode: dontAsk
                background: true
                ---
                Inspect the code.
                """.getBytes(StandardCharsets.UTF_8), "test.md", Source.PROJECT);

        assertEquals("claude-3-5-haiku-latest", definition.model());
        assertEquals(8, definition.maxTurns());
        assertEquals(Mode.DEFAULT, definition.permissionMode());
        assertTrue(definition.dontAsk());
        assertTrue(definition.background());
        assertEquals(java.util.List.of("read_file", "grep"), definition.tools());
        assertEquals("Inspect the code.\n", definition.systemPrompt());
    }

    @Test
    void defaultsMissingOrInvalidModelToInherit() {
        Definition missing = Parser.parseDefinition("""
                ---
                name: Default
                description: Default role
                ---
                body
                """.getBytes(StandardCharsets.UTF_8), "missing.md", Source.BUILTIN);
        Definition invalid = Parser.parseDefinition("""
                ---
                name: Invalid
                description: Invalid role
                model: 42
                ---
                body
                """.getBytes(StandardCharsets.UTF_8), "invalid.md", Source.BUILTIN);

        assertEquals("inherit", missing.model());
        assertEquals("inherit", invalid.model());
    }

    @Test
    void parsesWorktreeIsolationAndFallsBackForUnknownValues() {
        Definition isolated = Parser.parseDefinition("""
                ---
                name: Isolated
                description: Isolated role
                isolation: worktree
                ---
                body
                """.getBytes(StandardCharsets.UTF_8), "isolated.md", Source.PROJECT);
        Definition invalid = Parser.parseDefinition("""
                ---
                name: InvalidIsolation
                description: Invalid role
                isolation: unknown
                ---
                body
                """.getBytes(StandardCharsets.UTF_8), "invalid.md", Source.PROJECT);

        assertEquals("worktree", isolated.isolation());
        assertEquals("", invalid.isolation());
    }

    @Test
    void rejectsMissingRequiredMetadataAndUnclosedFrontmatter() {
        assertThrows(IllegalArgumentException.class, () -> Parser.parseDefinition("""
                ---
                description: no name
                ---
                body
                """.getBytes(StandardCharsets.UTF_8), "bad.md", Source.USER));
        assertThrows(IllegalArgumentException.class, () -> Parser.parseDefinition("""
                ---
                name: broken
                description: Broken
                """.getBytes(StandardCharsets.UTF_8), "bad.md", Source.USER));
    }
}
