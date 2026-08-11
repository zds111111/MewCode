package com.mewcode.conversation;

import com.mewcode.llm.ToolCall;
import com.mewcode.llm.ToolResult;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Consumer;

public final class ConversationManager {
    private final List<Message> messages = new ArrayList<>();
    private final ReentrantLock lock = new ReentrantLock();
    private final Consumer<Message> onAppend;
    private final Consumer<List<Message>> onReplace;

    public ConversationManager() {
        this(null, null);
    }

    public ConversationManager(Consumer<Message> onAppend, Consumer<List<Message>> onReplace) {
        this.onAppend = onAppend;
        this.onReplace = onReplace;
    }

    public static ConversationManager fromMessages(
            List<Message> messages,
            Consumer<Message> onAppend,
            Consumer<List<Message>> onReplace) {
        ConversationManager conversation = new ConversationManager(onAppend, onReplace);
        conversation.replaceSilently(messages);
        return conversation;
    }

    public void addUserMessage(String text) {
        append(new Message(Message.Role.USER, text));
    }

    public void addAssistantMessage(String text) {
        append(new Message(Message.Role.ASSISTANT, text));
    }

    public void addAssistantToolCalls(String text, List<ToolCall> toolCalls) {
        append(new Message(Message.Role.ASSISTANT, text, toolCalls, List.of()));
    }

    public void addToolResults(List<ToolResult> toolResults) {
        append(new Message(Message.Role.TOOL, "", List.of(), toolResults));
    }

    private void append(Message message) {
        lock.lock();
        try {
            messages.add(message);
        } finally {
            lock.unlock();
        }
        if (onAppend != null) {
            onAppend.accept(message);
        }
    }

    public List<Message> getMessages() {
        lock.lock();
        try {
            return List.copyOf(messages);
        } finally {
            lock.unlock();
        }
    }

    /** 用一个不可变快照整体替换会话消息。 */
    public void replaceMessages(List<Message> replacement) {
        List<Message> snapshot = replacement == null ? List.of() : List.copyOf(replacement);
        lock.lock();
        try {
            messages.clear();
            messages.addAll(snapshot);
        } finally {
            lock.unlock();
        }
        if (onReplace != null) {
            onReplace.accept(snapshot);
        }
    }

    private void replaceSilently(List<Message> replacement) {
        lock.lock();
        try {
            messages.clear();
            if (replacement != null) {
                messages.addAll(List.copyOf(replacement));
            }
        } finally {
            lock.unlock();
        }
    }

    public Optional<Message.Role> lastRole() {
        lock.lock();
        try {
            return messages.isEmpty()
                    ? Optional.empty()
                    : Optional.of(messages.getLast().role());
        } finally {
            lock.unlock();
        }
    }
}
