package com.mewcode.subagent;

import com.mewcode.permission.Mode;

import java.util.List;
import java.util.Objects;

/** Markdown frontmatter 解析出的子 Agent 角色定义。 */
public record Definition(
        String name,
        String description,
        List<String> tools,
        List<String> disallowedTools,
        String model,
        int maxTurns,
        Mode permissionMode,
        boolean dontAsk,
        boolean background,
        String systemPrompt,
        String filePath,
        Source source,
        String isolation) {

    public Definition {
        name = Objects.requireNonNullElse(name, "").strip();
        description = Objects.requireNonNullElse(description, "").strip();
        tools = List.copyOf(tools == null ? List.of() : tools);
        disallowedTools = List.copyOf(disallowedTools == null ? List.of() : disallowedTools);
        model = Objects.requireNonNullElse(model, "inherit").strip();
        maxTurns = Math.max(0, maxTurns);
        permissionMode = permissionMode == null ? Mode.DEFAULT : permissionMode;
        systemPrompt = Objects.requireNonNullElse(systemPrompt, "");
        filePath = Objects.requireNonNullElse(filePath, "");
        source = source == null ? Source.BUILTIN : source;
        isolation = "worktree".equals(Objects.requireNonNullElse(isolation, "").strip())
                ? "worktree"
                : "";
    }

    public boolean isFork() {
        return "__fork__".equals(name);
    }
}
