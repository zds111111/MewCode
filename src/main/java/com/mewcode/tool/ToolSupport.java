package com.mewcode.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

final class ToolSupport {
    static final ObjectMapper JSON = new ObjectMapper();
    private static final String REDACTED = "[REDACTED]";
    private static final Pattern YAML_API_KEY = Pattern.compile(
            "(?i)((?:api[_-]?key|apiKey)\\s*:\\s*)([^\\s#]+)");
    private static final Pattern ENV_API_KEY = Pattern.compile(
            "(?i)((?:api[_-]?key|apiKey)\\s*=\\s*)(\\S+)");
    private static final Pattern JSON_API_KEY = Pattern.compile(
            "(?i)(\"(?:api[_-]?key|apiKey)\"\\s*:\\s*\")([^\"]*)(\")");
    private static final Pattern BEARER_TOKEN = Pattern.compile("(?i)(Bearer\\s+)(\\S+)");

    private ToolSupport() {
    }

    static JsonNode parseArguments(String rawArguments) throws Exception {
        String normalized = rawArguments == null || rawArguments.isBlank() ? "{}" : rawArguments;
        JsonNode node = JSON.readTree(normalized);
        if (node == null || !node.isObject()) {
            throw new IllegalArgumentException("工具参数必须是 JSON 对象");
        }
        return node;
    }

    static String requiredText(JsonNode arguments, String field) {
        String value = requiredString(arguments, field);
        if (value.isBlank()) {
            throw new IllegalArgumentException("缺少字符串参数：" + field);
        }
        return value;
    }

    static String requiredString(JsonNode arguments, String field) {
        JsonNode node = arguments.get(field);
        if (node == null || !node.isTextual()) {
            throw new IllegalArgumentException("缺少字符串参数：" + field);
        }
        return node.asText();
    }

    static String optionalText(JsonNode arguments, String field) {
        JsonNode node = arguments.get(field);
        return node == null || node.isNull() ? null : node.asText();
    }

    static Map<String, Object> objectSchema(Map<String, String> descriptions, List<String> required) {
        Map<String, Object> properties = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : descriptions.entrySet()) {
            Map<String, Object> property = new LinkedHashMap<>();
            property.put("type", "string");
            property.put("description", entry.getValue());
            properties.put(entry.getKey(), property);
        }
        Map<String, Object> schema = new LinkedHashMap<>();
        schema.put("type", "object");
        schema.put("properties", properties);
        schema.put("required", new ArrayList<>(required));
        schema.put("additionalProperties", false);
        return schema;
    }

    static ToolExecutionResult redactSecrets(ToolExecutionResult result) {
        String content = result.content();
        content = YAML_API_KEY.matcher(content).replaceAll("$1" + REDACTED);
        content = ENV_API_KEY.matcher(content).replaceAll("$1" + REDACTED);
        content = JSON_API_KEY.matcher(content).replaceAll("$1" + REDACTED + "$3");
        content = BEARER_TOKEN.matcher(content).replaceAll("$1" + REDACTED);
        return new ToolExecutionResult(content, result.isError());
    }
}
