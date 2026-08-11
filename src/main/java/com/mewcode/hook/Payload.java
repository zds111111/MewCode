package com.mewcode.hook;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

import java.util.LinkedHashMap;
import java.util.Map;

/** 事件分派时传递给条件和动作的结构化上下文。 */
public final class Payload {
    private static final ObjectMapper JSON = new ObjectMapper()
            .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);

    private final Map<String, Object> data;

    public Payload(Map<String, Object> data) {
        this.data = Map.copyOf(data == null ? Map.of() : new LinkedHashMap<>(data));
    }

    public String getByPath(String path) {
        if (path == null || path.isBlank()) {
            return "";
        }
        Object current = data;
        for (String segment : path.split("\\.")) {
            if (!(current instanceof Map<?, ?> map)) {
                return "";
            }
            current = map.get(segment);
            if (current == null) {
                return "";
            }
        }
        if (current instanceof String text) {
            return text;
        }
        if (current instanceof Number || current instanceof Boolean) {
            return String.valueOf(current);
        }
        try {
            return JSON.writeValueAsString(current);
        } catch (Exception exception) {
            return "";
        }
    }

    public String toSortedJson() {
        try {
            return JSON.writeValueAsString(data);
        } catch (Exception exception) {
            throw new IllegalStateException("无法序列化 Hook payload", exception);
        }
    }

    public Map<String, Object> data() {
        return data;
    }
}
