package com.mewcode.tool;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class EditFileTool implements Tool {
    @Override
    public String name() {
        return "edit_file";
    }

    @Override
    public String description() {
        return "只在原文片段唯一匹配时替换文件内容。修改已有文件前必须先读取目标文件内容。";
    }

    @Override
    public Map<String, Object> schema() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("path", "要修改的文件路径");
        fields.put("old_string", "必须在文件中唯一出现的原文片段");
        fields.put("new_string", "替换后的文本片段");
        return ToolSupport.objectSchema(fields, List.of("path", "old_string", "new_string"));
    }

    @Override
    public boolean readOnly() {
        return false;
    }

    @Override
    public ToolExecutionResult execute(JsonNode arguments) {
        try {
            Path path = ToolContext.current().resolvePath(ToolSupport.requiredText(arguments, "path"));
            String oldString = ToolSupport.requiredText(arguments, "old_string");
            String newString = ToolSupport.requiredString(arguments, "new_string");
            String content = Files.readString(path);
            int count = occurrences(content, oldString);
            if (count == 0) {
                return ToolExecutionResult.error("未找到匹配的内容");
            }
            if (count > 1) {
                return ToolExecutionResult.error(
                        "匹配到 %d 处，old_string 不唯一，请提供更长上下文使其唯一".formatted(count));
            }
            Files.writeString(path, content.replace(oldString, newString));
            return ToolExecutionResult.ok("已修改：" + path);
        } catch (IllegalArgumentException exception) {
            return ToolExecutionResult.error(exception.getMessage());
        } catch (IOException exception) {
            return ToolExecutionResult.error("修改文件失败：" + safeMessage(exception));
        }
    }

    private static int occurrences(String text, String needle) {
        int count = 0;
        int position = 0;
        while ((position = text.indexOf(needle, position)) >= 0) {
            count++;
            position += needle.length();
        }
        return count;
    }

    private static String safeMessage(Exception exception) {
        return exception.getMessage() == null ? "I/O 错误" : exception.getMessage();
    }
}
