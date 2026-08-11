package com.mewcode.compact;

import com.mewcode.conversation.Message;
import com.mewcode.llm.ToolCall;
import com.mewcode.llm.ToolResult;
import com.mewcode.llm.Usage;

import java.nio.charset.StandardCharsets;
import java.util.List;

/** 基于供应商 usage 锚点和消息增量的轻量 token 估算。 */
public final class Token {
    private Token() {
    }

    public static long usageAnchor(Usage usage) {
        if (usage == null) {
            return 0;
        }
        return usage.inputTokens()
                + usage.outputTokens()
                + usage.cacheReadInputTokens().orElse(0)
                + usage.cacheCreationInputTokens().orElse(0);
    }

    public static long estimateTokens(long anchor, List<Message> messages, int anchorMessageCount) {
        int safeStart = Math.min(Math.max(anchorMessageCount, 0), messages.size());
        return anchor + (long) Math.ceil(
                messageBytes(messages.subList(safeStart, messages.size()))
                        / CompactConstants.ESTIMATE_CHARS_PER_TOKEN);
    }

    public static long estimateMessages(List<Message> messages) {
        return estimateTokens(0, messages, 0);
    }

    public static int messageBytes(List<Message> messages) {
        long bytes = 0;
        for (Message message : messages) {
            bytes += utf8Bytes(message.content());
            for (ToolCall call : message.toolCalls()) {
                bytes += utf8Bytes(call.arguments());
            }
            for (ToolResult result : message.toolResults()) {
                bytes += utf8Bytes(result.content());
            }
        }
        return bytes > Integer.MAX_VALUE ? Integer.MAX_VALUE : (int) bytes;
    }

    public static int utf8Bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }
}
