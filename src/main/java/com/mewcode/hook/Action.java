package com.mewcode.hook;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;

/** Hook 命中后可执行的四种动作。 */
public sealed interface Action permits Action.Shell, Action.Prompt, Action.Http, Action.Subagent {
    record Shell(String command) implements Action {
        public Shell {
            command = requireText(command, "command");
        }
    }

    record Prompt(String text) implements Action {
        public Prompt {
            text = requireText(text, "text");
        }
    }

    record Http(String url, String method, Map<String, String> headers, String bodyTemplate) implements Action {
        public Http {
            url = requireText(url, "url");
            method = method == null || method.isBlank() ? "POST" : method.strip().toUpperCase(java.util.Locale.ROOT);
            headers = Map.copyOf(headers == null ? Map.of() : new LinkedHashMap<>(headers));
        }
    }

    record Subagent(String agentName, String prompt) implements Action {
        public Subagent {
            agentName = requireText(agentName, "agentName");
            prompt = requireText(prompt, "prompt");
        }
    }

    private static String requireText(String value, String field) {
        String normalized = Objects.requireNonNull(value, field).strip();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException(field + " 不能为空");
        }
        return normalized;
    }
}
