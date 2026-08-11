package com.mewcode.conversation;

import com.mewcode.llm.ToolCall;
import com.mewcode.llm.ToolResult;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConversationTest {
    @Test
    void preservesMessageOrder() {
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage("你好");
        conversation.addAssistantMessage("你好，有什么可以帮你？");

        assertEquals(
                new Message(Message.Role.USER, "你好"),
                conversation.getMessages().get(0));
        assertEquals(
                new Message(Message.Role.ASSISTANT, "你好，有什么可以帮你？"),
                conversation.getMessages().get(1));
    }

    @Test
    void returnsImmutableSnapshot() {
        ConversationManager conversation = new ConversationManager();

        assertThrows(
                UnsupportedOperationException.class,
                () -> conversation.getMessages().add(new Message(Message.Role.USER, "test")));
    }

    @Test
    void preservesToolCallAndResultRounds() {
        ConversationManager conversation = new ConversationManager();
        conversation.addAssistantToolCalls("我来读取文件", List.of(new ToolCall("call-1", "read_file", "{}")));
        conversation.addToolResults(List.of(new ToolResult("call-1", "内容", false)));

        assertEquals(Message.Role.ASSISTANT, conversation.getMessages().get(0).role());
        assertEquals("read_file", conversation.getMessages().get(0).toolCalls().getFirst().name());
        assertEquals(Message.Role.TOOL, conversation.getMessages().get(1).role());
        assertEquals("内容", conversation.getMessages().get(1).toolResults().getFirst().content());
    }

    @Test
    void exposesLastRoleForHistoryFinalization() {
        ConversationManager conversation = new ConversationManager();

        assertTrue(conversation.lastRole().isEmpty());
        conversation.addUserMessage("你好");
        assertEquals(Message.Role.USER, conversation.lastRole().orElseThrow());
        conversation.addAssistantMessage("你好");
        assertEquals(Message.Role.ASSISTANT, conversation.lastRole().orElseThrow());
    }

    @Test
    void replacesMessagesUsingAnIndependentSnapshot() {
        ConversationManager conversation = new ConversationManager();
        List<Message> replacement = new java.util.ArrayList<>(List.of(Message.user("新的上下文")));

        conversation.replaceMessages(replacement);
        replacement.add(Message.assistant("外部修改"));

        assertEquals(List.of(Message.user("新的上下文")), conversation.getMessages());
        conversation.replaceMessages(null);
        assertTrue(conversation.getMessages().isEmpty());
    }

    @Test
    void invokesCallbacksAfterAppendingAndReplacingMessages() {
        List<Message> appended = new CopyOnWriteArrayList<>();
        List<List<Message>> replacements = new CopyOnWriteArrayList<>();
        ConversationManager conversation = new ConversationManager(appended::add, replacements::add);

        conversation.addUserMessage("用户消息");
        conversation.addAssistantMessage("助手消息");
        conversation.replaceMessages(List.of(Message.user("压缩后消息")));

        assertEquals(List.of(Message.user("用户消息"), Message.assistant("助手消息")), appended);
        assertEquals(List.of(List.of(Message.user("压缩后消息"))), replacements);
    }

    @Test
    void restoresExistingMessagesWithoutReplayingPersistenceCallbacks() {
        List<Message> appended = new CopyOnWriteArrayList<>();
        ConversationManager conversation = ConversationManager.fromMessages(
                List.of(Message.user("已恢复")),
                appended::add,
                ignored -> {
                });

        assertEquals(List.of(Message.user("已恢复")), conversation.getMessages());
        assertTrue(appended.isEmpty());
    }
}
