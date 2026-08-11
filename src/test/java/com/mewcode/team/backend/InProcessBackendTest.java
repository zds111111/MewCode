package com.mewcode.team.backend;

import com.mewcode.agent.Agent;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.task.Manager;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class InProcessBackendTest {
    @Test
    void rejectsIncompleteSpawnDependencies() {
        InProcessBackend backend = new InProcessBackend();
        SpawnRequest request = new SpawnRequest(
                "demo", "alice", "agent-1", "", "", "", "", "task", false, null, null, null);

        assertThrows(java.io.IOException.class, () -> backend.spawn(request));
        assertEquals(com.mewcode.team.BackendType.IN_PROCESS, backend.type());
    }
}
