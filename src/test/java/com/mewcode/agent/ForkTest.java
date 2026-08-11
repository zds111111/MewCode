package com.mewcode.agent;

import com.mewcode.conversation.Message;
import com.mewcode.llm.ToolCall;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ForkTest {
    @Test
    void clonesMessagesRepairsDanglingToolCallsAndAddsBoilerplate() {
        List<Message> forked = Fork.buildForkedMessages(List.of(
                Message.user("parent request"),
                new Message(
                        Message.Role.ASSISTANT,
                        "",
                        List.of(new ToolCall("call-1", "read_file", "{}")),
                        List.of())),
                "child task");

        assertEquals(4, forked.size());
        assertEquals(Message.Role.TOOL, forked.get(2).role());
        assertEquals("call-1", forked.get(2).toolResults().getFirst().toolCallId());
        assertTrue(forked.getLast().content().contains(Fork.FORK_BOILERPLATE_TAG));
        assertTrue(forked.getLast().content().contains("child task"));
        assertTrue(Fork.isForkContext(forked));
    }
}
