package com.mewcode.tool;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import java.util.stream.Stream;

final class GrepTool implements Tool {
    private final Path defaultRoot;

    GrepTool(Path defaultRoot) {
        this.defaultRoot = defaultRoot;
    }

    @Override
    public String name() {
        return "grep";
    }

    @Override
    public String description() {
        return "在文本文件中按 Java 正则表达式搜索，返回文件、行号和匹配行。需要查找代码或文本内容时优先使用此工具，不要用命令替代。";
    }

    @Override
    public Map<String, Object> schema() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("pattern", "Java 正则表达式搜索模式");
        fields.put("path", "可选的搜索根目录，默认当前工作目录");
        fields.put("glob", "可选的文件 glob 过滤，例如 **/*.java");
        return ToolSupport.objectSchema(fields, List.of("pattern"));
    }

    @Override
    public boolean readOnly() {
        return true;
    }

    @Override
    public ToolExecutionResult execute(JsonNode arguments) {
        try {
            Pattern pattern = Pattern.compile(ToolSupport.requiredText(arguments, "pattern"));
            String rawPath = ToolSupport.optionalText(arguments, "path");
            String glob = ToolSupport.optionalText(arguments, "glob");
            ToolContext context = ToolContext.current();
            Path root = rawPath == null || rawPath.isBlank()
                    ? context.cwd().orElse(defaultRoot)
                    : context.resolvePath(rawPath);
            if (!Files.exists(root)) {
                return ToolExecutionResult.error("搜索路径不存在：" + root);
            }
            List<Path> files;
            try (Stream<Path> paths = Files.walk(root)) {
                files = paths.filter(Files::isRegularFile)
                        .filter(path -> glob == null || glob.isBlank()
                                || GlobTool.matches(glob, root.relativize(path).toString().replace('\\', '/')))
                        .sorted(Comparator.comparing(Path::toString))
                        .toList();
            }
            List<String> matches = new ArrayList<>();
            boolean truncated = false;
            for (Path file : files) {
                if (Thread.currentThread().isInterrupted()) {
                    return ToolExecutionResult.error("搜索内容已取消");
                }
                if (matches.size() >= 100) {
                    truncated = true;
                    break;
                }
                searchFile(root, file, pattern, matches);
            }
            if (matches.isEmpty()) {
                return ToolExecutionResult.ok("无命中");
            }
            String output = String.join("\n", matches);
            if (truncated) {
                output += "\n[truncated]";
            }
            return ToolExecutionResult.ok(Truncate.byLinesAndBytes(output, 100, 30_000));
        } catch (PatternSyntaxException exception) {
            return ToolExecutionResult.error("正则表达式无效：" + exception.getDescription());
        } catch (IllegalArgumentException exception) {
            return ToolExecutionResult.error(exception.getMessage());
        } catch (IOException exception) {
            return ToolExecutionResult.error("搜索内容失败：" + safeMessage(exception));
        }
    }

    private static void searchFile(Path root, Path file, Pattern pattern, List<String> matches) throws IOException {
        try (BufferedReader reader = Files.newBufferedReader(file)) {
            String line;
            int lineNumber = 0;
            while ((line = reader.readLine()) != null && matches.size() < 100) {
                if (Thread.currentThread().isInterrupted()) {
                    return;
                }
                lineNumber++;
                if (pattern.matcher(line).find()) {
                    String relative = root.relativize(file).toString().replace('\\', '/');
                    matches.add("%s:%d:%s".formatted(relative, lineNumber, line));
                }
            }
        } catch (java.nio.charset.MalformedInputException ignored) {
            // 二进制或非文本编码文件不参与文本搜索。
        }
    }

    private static String safeMessage(Exception exception) {
        return exception.getMessage() == null ? "I/O 错误" : exception.getMessage();
    }
}
