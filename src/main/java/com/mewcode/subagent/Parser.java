package com.mewcode.subagent;

import com.mewcode.permission.Mode;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

/** 解析带 YAML frontmatter 的子 Agent Markdown 定义。 */
public final class Parser {
    static final Pattern AGENT_NAME_REGEX = Pattern.compile("^[A-Za-z][A-Za-z0-9-_]{0,31}$");

    private Parser() {
    }

    public static Definition parseDefinition(byte[] data, String filePath, Source source) {
        String content = new String(data == null ? new byte[0] : data, StandardCharsets.UTF_8);
        if (!content.isEmpty() && content.charAt(0) == '\ufeff') {
            content = content.substring(1);
        }
        Parts parts = split(content);
        if (parts == null) {
            throw new IllegalArgumentException("子 Agent 定义缺少已闭合的 frontmatter");
        }
        Map<String, Object> values = yamlMap(parts.frontMatter());
        String name = requiredString(values, "name");
        if (!AGENT_NAME_REGEX.matcher(name).matches()) {
            throw new IllegalArgumentException("子 Agent 名称不合法：" + name);
        }
        String description = requiredString(values, "description");
        String model = optionalString(values, "model");
        if (model.isBlank()) {
            if (values.containsKey("model")) {
                System.err.println("subagent: model 不是非空字符串，已继承父 Agent 模型：" + filePath);
            }
            model = "inherit";
        }
        String permissionValue = optionalString(values, "permissionMode");
        if (permissionValue.isBlank()) {
            permissionValue = optionalString(values, "permission_mode");
        }
        final String parsedPermissionValue = permissionValue;
        boolean dontAsk = "dontAsk".equalsIgnoreCase(parsedPermissionValue);
        Mode permissionMode = dontAsk
                ? Mode.DEFAULT
                : Mode.parse(parsedPermissionValue).orElseGet(() -> {
                    if (!parsedPermissionValue.isBlank()) {
                        System.err.println("subagent: 未知 permissionMode，已使用 default：" + filePath);
                    }
                    return Mode.DEFAULT;
                });
        String isolation = optionalString(values, "isolation");
        if (!isolation.isEmpty() && !"worktree".equals(isolation)) {
            System.err.println("subagent: 未知 isolation，已禁用隔离：" + filePath);
            isolation = "";
        }
        return new Definition(
                name,
                description,
                stringList(values.get("tools")),
                stringList(firstPresent(values, "disallowedTools", "disallowed_tools")),
                model,
                positiveInt(values.get("maxTurns"), values.get("max_turns")),
                permissionMode,
                dontAsk,
                booleanValue(values.get("background")),
                parts.body(),
                filePath,
                source,
                isolation);
    }

    public static Definition parseFile(Path path, Source source) throws IOException {
        return parseDefinition(Files.readAllBytes(path), path.toAbsolutePath().normalize().toString(), source);
    }

    private static Parts split(String content) {
        if (!content.startsWith("---")) {
            return null;
        }
        int firstEnd = content.indexOf('\n');
        if (firstEnd < 0 || !content.substring(0, firstEnd).strip().equals("---")) {
            return null;
        }
        int cursor = firstEnd + 1;
        while (cursor <= content.length()) {
            int lineEnd = content.indexOf('\n', cursor);
            int end = lineEnd < 0 ? content.length() : lineEnd;
            if (content.substring(cursor, end).strip().equals("---")) {
                return new Parts(content.substring(firstEnd + 1, cursor),
                        lineEnd < 0 ? "" : content.substring(lineEnd + 1));
            }
            if (lineEnd < 0) {
                return null;
            }
            cursor = lineEnd + 1;
        }
        return null;
    }

    private static Map<String, Object> yamlMap(String frontMatter) {
        Object loaded = new Yaml().load(frontMatter);
        if (!(loaded instanceof Map<?, ?> raw)) {
            throw new IllegalArgumentException("子 Agent frontmatter 必须是 YAML 对象");
        }
        Map<String, Object> values = new LinkedHashMap<>();
        raw.forEach((key, value) -> values.put(String.valueOf(key), value));
        return values;
    }

    private static String requiredString(Map<String, Object> values, String key) {
        String value = optionalString(values, key);
        if (value.isBlank()) {
            throw new IllegalArgumentException("缺少必填字段：" + key);
        }
        return value;
    }

    private static String optionalString(Map<String, Object> values, String key) {
        Object value = values.get(key);
        return value instanceof String text ? text.strip() : "";
    }

    private static Object firstPresent(Map<String, Object> values, String first, String second) {
        return values.containsKey(first) ? values.get(first) : values.get(second);
    }

    private static List<String> stringList(Object value) {
        if (value instanceof Collection<?> collection) {
            List<String> result = new ArrayList<>();
            for (Object item : collection) {
                if (item instanceof String text && !text.isBlank()) {
                    result.add(text.strip());
                }
            }
            return result;
        }
        return value instanceof String text && !text.isBlank() ? List.of(text.strip()) : List.of();
    }

    private static int positiveInt(Object first, Object second) {
        Object value = first == null ? second : first;
        return value instanceof Number number && number.longValue() >= 0
                && number.longValue() <= Integer.MAX_VALUE ? number.intValue() : 0;
    }

    private static boolean booleanValue(Object value) {
        return value instanceof Boolean bool && bool;
    }

    private record Parts(String frontMatter, String body) {
    }
}
