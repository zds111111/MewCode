package com.mewcode.team;

import com.mewcode.task.Manager;
import com.mewcode.team.mailbox.Mailbox;
import com.mewcode.team.mailbox.Message;
import com.mewcode.team.mailbox.MessageType;
import com.mewcode.team.registry.AgentNameRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LeadMailboxTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void pollsLeadMailboxAndMarksMessagesRead() throws Exception {
        TeamManager manager = new TeamManager(
                temporaryDirectory.resolve("home"),
                temporaryDirectory.resolve("project"),
                null,
                new Manager(),
                new AgentNameRegistry());
        Team team = manager.create("demo", "test");
        new Mailbox(team.mailboxDir()).write(
                team.leadAgentId(),
                new Message("alice", "完成了 AgentTool.java", 0, false, "", MessageType.TEXT, "", null));

        var messages = manager.pollLeadMailboxes();

        assertEquals(1, messages.size());
        assertTrue(messages.getFirst().text().contains("AgentTool.java"));
        assertTrue(new Mailbox(team.mailboxDir()).read(team.leadAgentId()).getFirst().read());
    }
}
