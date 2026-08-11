package com.mewcode.team.registry;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentNameRegistryTest {
    @Test
    void maintainsBidirectionalMappingsAcrossReplacement() {
        AgentNameRegistry registry = new AgentNameRegistry();
        registry.register("alice", "agent-123");
        assertEquals("agent-123", registry.resolve("alice").orElseThrow());
        assertEquals("alice", registry.nameOf("agent-123").orElseThrow());

        registry.register("alice", "agent-456");
        assertFalse(registry.nameOf("agent-123").isPresent());
        assertEquals("agent-456", registry.resolve("alice").orElseThrow());

        registry.register("bob", "agent-456");
        assertFalse(registry.resolve("alice").isPresent());
        assertEquals("bob", registry.nameOf("agent-456").orElseThrow());

        registry.unregisterByAgentId("agent-456");
        assertTrue(registry.snapshot().isEmpty());
    }
}
