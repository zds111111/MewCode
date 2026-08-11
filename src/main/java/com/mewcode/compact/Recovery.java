package com.mewcode.compact;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.llm.ToolDefinition;

import java.util.List;

/** 构造摘要后恢复段的纯函数。 */
public final class Recovery {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String BOUNDARY_NOTICE = """
            ## 边界提示
            摘要可能无法精确还原文件原文、错误原文或用户原话。需要这些原文时，请使用文件读取工具重新读取，不要仅凭摘要猜测。
            """;

    private Recovery() {
    }

    public static String buildAttachment(List<FileReadRecord> records, List<ToolDefinition> tools) {
        StringBuilder text = new StringBuilder("## 最近读取过的文件\n");
        records.stream()
                .limit(CompactConstants.RECOVERY_FILE_LIMIT)
                .forEach(record -> appendFile(text, record));
        text.append("\n## 当前可用工具\n");
        for (ToolDefinition tool : tools) {
            text.append("- ").append(tool.name()).append(": ").append(tool.description()).append('\n');
            text.append("  schema: ").append(schema(tool)).append('\n');
        }
        text.append('\n').append(BOUNDARY_NOTICE.strip()).append('\n');
        return text.toString();
    }

    private static void appendFile(StringBuilder text, FileReadRecord record) {
        int limit = (int) (CompactConstants.RECOVERY_TOKENS_PER_FILE
                * CompactConstants.ESTIMATE_CHARS_PER_TOKEN);
        String content = record.content();
        boolean truncated = content.length() > limit;
        if (truncated) {
            content = content.substring(0, limit);
        }
        text.append("### ").append(record.path()).append('\n');
        text.append("读取时间: ").append(record.timestamp()).append('\n');
        text.append("```\n").append(content);
        if (truncated) {
            text.append("\n(content truncated)");
        }
        text.append("\n```\n");
    }

    private static String schema(ToolDefinition tool) {
        try {
            return JSON.writeValueAsString(tool.inputSchema());
        } catch (JsonProcessingException exception) {
            return "{}";
        }
    }
}
