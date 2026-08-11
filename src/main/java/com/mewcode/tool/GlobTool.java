package com.mewcode.tool;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

final class GlobTool implements Tool {
    private final Path defaultRoot;

    GlobTool(Path defaultRoot) {
        this.defaultRoot = defaultRoot;
    }

    @Override
    public String name() {
        return "glob";
    }

    @Override
    public String description() {
        return "按 glob 模式查找文件，例如 **/*.java。需要查找文件路径时优先使用此工具，不要用命令替代。";
    }

    @Override
    public Map<String, Object> schema() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("pattern", "glob 文件匹配模式，例如 **/*.java");
        fields.put("path", "可选的搜索根目录，默认当前工作目录");
        return ToolSupport.objectSchema(fields, List.of("pattern"));
    }

    @Override
    public boolean readOnly() {
        return true;
    }

    @Override
    public ToolExecutionResult execute(JsonNode arguments) {
        try {
            String requestedPattern = ToolSupport.requiredText(arguments, "pattern");
            String pattern = ".".equals(requestedPattern) ? "*" : requestedPattern;
            String rawPath = ToolSupport.optionalText(arguments, "path");
            ToolContext context = ToolContext.current();
            Path root = rawPath == null || rawPath.isBlank()
                    ? context.cwd().orElse(defaultRoot)
                    : context.resolvePath(rawPath);
            if (!Files.exists(root)) {
                return ToolExecutionResult.error("搜索路径不存在：" + root);
            }
            List<String> matches = new ArrayList<>();
            boolean truncated;
            try (Stream<Path> paths = Files.walk(root)) {
                List<String> found = new ArrayList<>();
                for (Path path : paths.filter(Files::isRegularFile).toList()) {
                    if (Thread.currentThread().isInterrupted()) {
                        return ToolExecutionResult.error("查找文件已取消");
                    }
                    String relative = root.relativize(path).toString().replace('\\', '/');
                    if (matches(pattern, relative)) {
                        found.add(relative);
                    }
                }
                found.sort(Comparator.naturalOrder());
                if (found.size() > 101) {
                    found = new ArrayList<>(found.subList(0, 101));
                }
                truncated = found.size() > 100;
                matches.addAll(found.subList(0, Math.min(100, found.size())));
            }
            return matches.isEmpty()
                    ? ToolExecutionResult.ok("无匹配")
                    : ToolExecutionResult.ok(String.join("\n", matches)
                    + (truncated ? "\n[truncated]" : ""));
        } catch (IllegalArgumentException exception) {
            return ToolExecutionResult.error(exception.getMessage());
        } catch (IOException exception) {
            return ToolExecutionResult.error("查找文件失败：" + safeMessage(exception));
        }
    }

    static boolean matches(String glob, String path) {
        return path.matches(toRegex(glob.replace('\\', '/')));
    }

    private static String toRegex(String glob) {
        StringBuilder regex = new StringBuilder("^");
        for (int index = 0; index < glob.length(); index++) {
            char character = glob.charAt(index);
            if (character == '*') {
                boolean doubleStar = index + 1 < glob.length() && glob.charAt(index + 1) == '*';
                if (doubleStar) {
                    index++;
                    if (index + 1 < glob.length() && glob.charAt(index + 1) == '/') {
                        index++;
                        regex.append("(?:.*/)?");
                    } else {
                        regex.append(".*");
                    }
                } else {
                    regex.append("[^/]*");
                }
            } else if (character == '?') {
                regex.append("[^/]");
            } else if ("\\.[]{}()+-^$|".indexOf(character) >= 0) {
                regex.append('\\').append(character);
            } else {
                regex.append(character);
            }
        }
        return regex.append('$').toString();
    }

    private static String safeMessage(Exception exception) {
        return exception.getMessage() == null ? "I/O 错误" : exception.getMessage();
    }
}
