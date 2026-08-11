package com.mewcode.agent;

import com.mewcode.conversation.Message;
import com.mewcode.llm.ToolCall;
import com.mewcode.llm.ToolResult;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Fork 子 Agent 的提示词标记与上下文检测辅助。 */
public final class Fork {
    public static final String FORK_BOILERPLATE_TAG = "<fork_boilerplate>";
    public static final String FORK_BOILERPLATE = """
            <fork_boilerplate>
            你是从主 Agent Fork 出来的独立工作进程。不要发起新的 Agent，也不要等待确认。
            直接完成分配的任务，最后用 Scope: 开头在 500 字以内汇报。
            </fork_boilerplate>
            """;

    private Fork() {
    }

    /**
     * 克隆父会话并补齐悬空的 tool_use，避免 Fork 请求携带无法配对的工具调用。
     */
    public static List<Message> buildForkedMessages(List<Message> parentMessages, String task) {
        List<Message> copy = new ArrayList<>();
        if (parentMessages != null) {
            for (Message message : parentMessages) {
                copy.add(new Message(
                        message.role(),
                        message.content(),
                        new ArrayList<>(message.toolCalls()),
                        new ArrayList<>(message.toolResults())));
            }
        }
        Set<String> completedCallIds = new HashSet<>();
        for (Message message : copy) {
            if (message.role() == Message.Role.TOOL) {
                message.toolResults().forEach(result -> completedCallIds.add(result.toolCallId()));
            }
        }
        if (!copy.isEmpty()) {
            Message last = copy.getLast();
            if (last.role() == Message.Role.ASSISTANT && !last.toolCalls().isEmpty()) {
                List<ToolResult> missing = last.toolCalls().stream()
                        .filter(call -> !completedCallIds.contains(call.id()))
                        .map(call -> new ToolResult(call.id(), "[forked, skipped]", true))
                        .toList();
                if (!missing.isEmpty()) {
                    copy.add(new Message(Message.Role.TOOL, "", List.of(), missing));
                }
            }
        }
        copy.add(Message.user(FORK_BOILERPLATE + "\n\n" + (task == null ? "" : task)));
        return List.copyOf(copy);
    }

    public static boolean isForkContext(List<Message> messages) {
        return messages != null && messages.stream()
                .anyMatch(message -> message.role() == Message.Role.USER
                        && message.content().contains(FORK_BOILERPLATE_TAG));
    }
}
