package com.mewcode.memory;

import com.mewcode.conversation.Message;

import java.util.List;

/** 自动记忆提取请求使用的固定提示。 */
public final class PromptTemplates {
    public static final String UPDATE_SYSTEM = """
            你负责维护 MewCode 的长期记忆。只记录未来跨会话有用、稳定且可执行的信息；
            不要记录一次性的闲聊、未经证实的猜测、完整工具输出或敏感凭据。

            仅返回 JSON 数组，不能有 Markdown 代码块或额外解释。每个元素只能是：
            {"action":"create","level":"project|user","type":"user_preference|correction_feedback|project_knowledge|reference_material","title":"...","slug":"lowercase_underscore_slug","content":"..."}
            {"action":"update","level":"project|user","filename":"existing.md","title":"...","content":"..."}
            {"action":"delete","level":"project|user","filename":"existing.md"}

            项目知识和参考资料通常归 project；用户偏好和纠正反馈通常归 user。
            若无需更新，返回 []。文件名、slug 不得包含路径分隔符。
            """;

    private PromptTemplates() {
    }

    public static String updateRequest(
            List<Message> recentMessages,
            String projectIndex,
            String userIndex) {
        StringBuilder text = new StringBuilder();
        text.append("## 项目级现有索引\n").append(blankAsNone(projectIndex));
        text.append("\n\n## 用户级现有索引\n").append(blankAsNone(userIndex));
        text.append("\n\n## 本轮对话\n");
        for (Message message : recentMessages) {
            text.append("### ").append(message.role().name().toLowerCase()).append('\n');
            if (!message.content().isBlank()) {
                text.append(message.content()).append('\n');
            }
            if (!message.toolCalls().isEmpty() || !message.toolResults().isEmpty()) {
                text.append("[含工具调用或工具结果，除非为长期规则否则不要记录]\n");
            }
        }
        return text.toString();
    }

    private static String blankAsNone(String value) {
        return value == null || value.isBlank() ? "（无）" : value;
    }
}
