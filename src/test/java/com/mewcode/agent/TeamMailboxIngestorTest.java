package com.mewcode.agent;

import com.mewcode.permission.Mode;
import com.mewcode.permission.PermissionEngine;
import com.mewcode.prompt.PromptSession;
import com.mewcode.team.BackendType;
import com.mewcode.team.TeammateContext;
import com.mewcode.team.mailbox.Message;
import com.mewcode.team.mailbox.MessageType;
import com.mewcode.team.mailbox.ReadUnreadResult;
import com.mewcode.tool.ToolRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TeamMailboxIngestorTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void injectsUnreadMessagesMarksThemReadAndAppliesPlanApproval() throws Exception {
        SessionRuntime runtime = SessionRuntime.create(temporaryDirectory, 128_000);
        Agent agent = new Agent(
                null,
                new ToolRegistry(),
                new PromptSession(),
                PermissionEngine.create(temporaryDirectory),
                runtime);
        agent.setPermissionMode(Mode.PLAN);
        List<Integer> marked = new ArrayList<>();
        TeammateContext context = new TeammateContext(
                "demo",
                "alice",
                "alice-id",
                BackendType.IN_PROCESS,
                () -> new ReadUnreadResult(
                        List.of(2),
                        List.of(new Message(
                                "lead",
                                "计划已批准，请开始实施。",
                                1_700_000_000_000L,
                                false,
                                "",
                                MessageType.PLAN_APPROVAL_RESPONSE,
                                "plan-1",
                                true))),
                marked::addAll);

        TeamMailboxIngestor.ingest(agent, runtime, context);

        assertEquals(Mode.DEFAULT, agent.permissionMode());
        assertEquals(List.of(2), marked);
        String reminder = String.join("\n", runtime.takeReminders());
        assertTrue(reminder.contains("<incoming-messages>"));
        assertTrue(reminder.contains("计划已批准"));
        assertTrue(reminder.contains("权限模式已切换为 default"));
    }
}
