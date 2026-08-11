package com.mewcode.permission;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.llm.ToolCall;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;
import org.yaml.snakeyaml.LoaderOptions;

import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** 单层权限配置及其无害降级加载逻辑。 */
record Settings(String defaultMode, List<String> allow, List<String> deny) {
    private static final ObjectMapper JSON = new ObjectMapper();

    Settings {
        allow = List.copyOf(allow == null ? List.of() : allow);
        deny = List.copyOf(deny == null ? List.of() : deny);
    }

    static Settings empty() {
        return new Settings(null, List.of(), List.of());
    }

    static Settings load(Path path) {
        if (path == null || !Files.isRegularFile(path)) {
            return empty();
        }
        try (Reader reader = Files.newBufferedReader(path)) {
            Object loaded = new Yaml(new SafeConstructor(new LoaderOptions())).load(reader);
            if (!(loaded instanceof Map<?, ?> root)) {
                return empty();
            }
            String defaultMode = string(root.get("defaultMode"));
            Object permissions = root.get("permissions");
            if (!(permissions instanceof Map<?, ?> permissionMap)) {
                return new Settings(defaultMode, List.of(), List.of());
            }
            return new Settings(
                    defaultMode,
                    strings(permissionMap.get("allow")),
                    strings(permissionMap.get("deny")));
        } catch (Exception ignored) {
            return empty();
        }
    }

    static RuleSet toRuleSet(Settings settings) {
        List<Rule> allow = parseRules(settings.allow(), true);
        List<Rule> deny = parseRules(settings.deny(), false);
        return new RuleSet(allow, deny);
    }

    private static List<Rule> parseRules(List<String> rules, boolean allow) {
        List<Rule> parsed = new ArrayList<>();
        for (String rule : rules) {
            try {
                parsed.add(Rule.parse(rule, allow));
            } catch (RuleParseException exception) {
                // 单条坏规则不得影响同一层中的其他规则。
                System.err.printf("rule \"%s\" parse failed: %s%n", rule, exception.getMessage());
            }
        }
        return List.copyOf(parsed);
    }

    static String friendlyName(String internal) {
        return switch (internal) {
            case "bash" -> "Bash";
            case "read_file" -> "Read";
            case "write_file" -> "Write";
            case "edit_file" -> "Edit";
            case "glob" -> "Glob";
            case "grep" -> "Grep";
            default -> internal == null ? "" : internal;
        };
    }

    static Category categorize(String internal, boolean readOnly) {
        if (readOnly) {
            return Category.READ;
        }
        return switch (internal) {
            case "write_file", "edit_file" -> Category.WRITE;
            default -> Category.EXEC;
        };
    }

    static TargetInfo extractTarget(ToolCall call) {
        String name = call.name();
        try {
            JsonNode input = JSON.readTree(call.arguments());
            if (input == null || !input.isObject()) {
                return new TargetInfo("", isFileTool(name), false);
            }
            return switch (name) {
                case "read_file", "write_file", "edit_file" -> required(input, "path", true);
                case "glob", "grep" -> optionalPath(input);
                case "bash" -> required(input, "command", false);
                default -> new TargetInfo("", false, false);
            };
        } catch (Exception ignored) {
            return new TargetInfo("", isFileTool(name), false);
        }
    }

    private static boolean isFileTool(String name) {
        return switch (name) {
            case "read_file", "write_file", "edit_file", "glob", "grep" -> true;
            default -> false;
        };
    }

    private static TargetInfo required(JsonNode input, String field, boolean file) {
        JsonNode value = input.get(field);
        return value == null || value.isNull() || !value.isTextual() || value.asText().isBlank()
                ? new TargetInfo("", file, false)
                : new TargetInfo(value.asText(), file, true);
    }

    private static TargetInfo optionalPath(JsonNode input) {
        JsonNode value = input.get("path");
        if (value == null || value.isNull()) {
            return new TargetInfo(".", true, true);
        }
        return !value.isTextual() || value.asText().isBlank()
                ? new TargetInfo("", true, false)
                : new TargetInfo(value.asText(), true, true);
    }

    private static String string(Object value) {
        return value instanceof String text ? text : null;
    }

    private static List<String> strings(Object value) {
        if (!(value instanceof List<?> values)) {
            return List.of();
        }
        List<String> result = new ArrayList<>();
        for (Object item : values) {
            if (item instanceof String text) {
                result.add(text);
            }
        }
        return result;
    }

    record TargetInfo(String target, boolean file, boolean ok) {
    }
}
