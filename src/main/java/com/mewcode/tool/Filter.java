package com.mewcode.tool;

import com.mewcode.subagent.Source;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** 将角色定义的白名单、黑名单和后台限制应用到工具列表。 */
public final class Filter {
    public static final Set<String> ALL_AGENT_DISALLOWED_TOOLS =
            Set.of("Agent", "TaskCreate", "TaskGet", "TaskList", "TaskStop", "TaskUpdate", "SendMessage");
    public static final Set<String> TEAMMATE_ALLOWED_TOOLS =
            Set.of("TaskCreate", "TaskGet", "TaskList", "TaskUpdate", "SendMessage");
    public static final Set<String> CUSTOM_AGENT_DISALLOWED_TOOLS = Set.of();
    public static final Set<String> ASYNC_AGENT_ALLOWED_TOOLS = Set.of(
            "read_file", "write_file", "edit_file", "glob", "grep", "bash", "InstallSkill");

    private Filter() {
    }

    public record Params(
            List<String> all,
            Source source,
            boolean background,
            List<String> allowed,
            List<String> disallowed,
            boolean teammate) {
    }

    public static List<String> applyAgentToolFilter(Params params) {
        List<String> result = new ArrayList<>(params.all() == null ? List.of() : params.all());
        result.removeIf(name -> ALL_AGENT_DISALLOWED_TOOLS.contains(name)
                && (!params.teammate() || !TEAMMATE_ALLOWED_TOOLS.contains(name)));
        if (params.source() != null && params.source() != Source.BUILTIN) {
            result.removeIf(CUSTOM_AGENT_DISALLOWED_TOOLS::contains);
        }
        if (params.background()) {
            result.removeIf(name -> !ASYNC_AGENT_ALLOWED_TOOLS.contains(name)
                    && !(params.teammate() && TEAMMATE_ALLOWED_TOOLS.contains(name))
                    && !isMcpOrSkill(name));
        }
        if (params.disallowed() != null) {
            result.removeIf(params.disallowed()::contains);
        }
        if (params.allowed() != null && !params.allowed().isEmpty()) {
            result.removeIf(name -> !params.allowed().contains(name));
        }
        return List.copyOf(result);
    }

    static boolean isMcpOrSkill(String name) {
        return name != null && (name.startsWith("mcp__") || name.startsWith("skill_"));
    }
}
