package com.mewcode.compact;

import com.mewcode.conversation.Message;
import com.mewcode.llm.ToolCall;
import com.mewcode.llm.ToolResult;

import java.util.List;

/** 生成并解析结构化会话摘要提示词。 */
public final class SummaryPrompt {
    private static final List<String> SECTIONS = List.of(
            "1. 主要请求和意图",
            "2. 关键技术概念",
            "3. 文件和代码段",
            "4. 错误和修复",
            "5. 问题解决过程",
            "6. 用户消息原文",
            "7. 待办任务",
            "8. 当前工作",
            "9. 可能的下一步");

    private SummaryPrompt() {
    }

    public static String build(List<Message> messages) {
        return """
                请压缩下面的会话历史。先在 <analysis> 标签内分析，再在 <summary> 标签内输出正式摘要。
                正式摘要必须包含以下九个固定小节，且“用户消息原文”要逐条保留所有用户消息的原文。
                %s

                不要调用工具，不要省略标签。会话历史如下：
                %s
                """.formatted(String.join("\n", SECTIONS), serialize(messages));
    }

    public static String extractSummary(String response) throws CompactException {
        int start = response.indexOf("<summary>");
        int end = response.indexOf("</summary>");
        if (start < 0 || end < 0 || end <= start) {
            throw new CompactException("摘要响应缺少 <summary> 标签");
        }
        String summary = response.substring(start + "<summary>".length(), end).strip();
        for (String section : SECTIONS) {
            if (!summary.contains(section)) {
                throw new CompactException("摘要响应缺少固定小节：" + section);
            }
        }
        return summary;
    }

    private static String serialize(List<Message> messages) {
        StringBuilder text = new StringBuilder();
        for (int index = 0; index < messages.size(); index++) {
            Message message = messages.get(index);
            text.append("\n--- message ").append(index + 1).append(" / ")
                    .append(message.role()).append(" ---\n")
                    .append(message.content()).append('\n');
            for (ToolCall call : message.toolCalls()) {
                text.append("tool_use ").append(call.id()).append(" ").append(call.name())
                        .append("\n").append(call.arguments()).append('\n');
            }
            for (ToolResult result : message.toolResults()) {
                text.append("tool_result ").append(result.toolCallId())
                        .append("\n").append(result.content()).append('\n');
            }
        }
        return text.toString();
    }
}
