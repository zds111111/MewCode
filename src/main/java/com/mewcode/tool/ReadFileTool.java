package com.mewcode.tool;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.AccessDeniedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class ReadFileTool implements Tool {
    @Override
    public String name() {
        return "read_file";
    }

    @Override
    public String description() {
        return "读取指定文本文件，并返回带行号的内容。编辑或写入已有文件前，应先用此工具读取相关内容。";
    }

    @Override
    public Map<String, Object> schema() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("path", "要读取的文件路径");
        return ToolSupport.objectSchema(fields, List.of("path"));
    }

    @Override
    public boolean readOnly() {
        return true;
    }

    @Override
    public ToolExecutionResult execute(JsonNode arguments) {
        try {
            Path path = ToolContext.current().resolvePath(ToolSupport.requiredText(arguments, "path"));
            if (!Files.exists(path)) {
                return ToolExecutionResult.error("文件不存在：" + path);
            }
            if (Files.isDirectory(path)) {
                return ToolExecutionResult.error("无法读取目录：" + path);
            }
            StringBuilder content = new StringBuilder();
            int byteCount = 0;
            try (BufferedReader reader = Files.newBufferedReader(path)) {
                String line;
                int lineNumber = 0;
                while ((line = reader.readLine()) != null) {
                    if (Thread.currentThread().isInterrupted()) {
                        return ToolExecutionResult.error("读取文件已取消");
                    }
                    lineNumber++;
                    String numbered = "%6d\t%s%n".formatted(lineNumber, line);
                    int bytes = numbered.getBytes(StandardCharsets.UTF_8).length;
                    if (lineNumber > 2000 || byteCount + bytes > 256 * 1024) {
                        content.append("[truncated]");
                        break;
                    }
                    content.append(numbered);
                    byteCount += bytes;
                }
            }
            return ToolExecutionResult.ok(content.toString());
        } catch (AccessDeniedException exception) {
            return ToolExecutionResult.error("文件不可读：" + exception.getFile());
        } catch (IllegalArgumentException exception) {
            return ToolExecutionResult.error(exception.getMessage());
        } catch (IOException exception) {
            return ToolExecutionResult.error("读取文件失败：" + safeMessage(exception));
        }
    }

    private static String safeMessage(Exception exception) {
        return exception.getMessage() == null ? "I/O 错误" : exception.getMessage();
    }
}
