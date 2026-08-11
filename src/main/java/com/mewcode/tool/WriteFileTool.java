package com.mewcode.tool;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class WriteFileTool implements Tool {
    @Override
    public String name() {
        return "write_file";
    }

    @Override
    public String description() {
        return "创建或完整覆盖写入文本文件，缺失的父目录会自动创建。若目标文件已存在，必须先读取相关内容再决定写入。";
    }

    @Override
    public Map<String, Object> schema() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("path", "要写入的文件路径");
        fields.put("content", "完整文件内容");
        return ToolSupport.objectSchema(fields, List.of("path", "content"));
    }

    @Override
    public boolean readOnly() {
        return false;
    }

    @Override
    public ToolExecutionResult execute(JsonNode arguments) {
        try {
            Path path = ToolContext.current().resolvePath(ToolSupport.requiredText(arguments, "path"));
            String content = ToolSupport.requiredString(arguments, "content");
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.writeString(path, content);
            return ToolExecutionResult.ok("已写入 %s（%d 字节）"
                    .formatted(path, content.getBytes(StandardCharsets.UTF_8).length));
        } catch (IllegalArgumentException exception) {
            return ToolExecutionResult.error(exception.getMessage());
        } catch (IOException exception) {
            return ToolExecutionResult.error("写入文件失败：" + safeMessage(exception));
        }
    }

    private static String safeMessage(Exception exception) {
        return exception.getMessage() == null ? "I/O 错误" : exception.getMessage();
    }
}
