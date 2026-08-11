package com.mewcode.team.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.mewcode.team.Team;
import com.mewcode.team.TeamManager;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolExecutionResult;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** 创建一个新的 Team 并返回其持久化位置。 */
public final class TeamCreateTool implements Tool {
    private final TeamManager manager;

    public TeamCreateTool(TeamManager manager) {
        this.manager = manager;
    }

    @Override
    public String name() {
        return "TeamCreate";
    }

    @Override
    public String description() {
        return "创建一个用于多 Agent 协作的 Team。";
    }

    @Override
    public Map<String, Object> schema() {
        return Map.of(
                "type", "object",
                "properties", Map.of(
                        "teamName", Map.of("type", "string", "description", "Team 名称"),
                        "description", Map.of("type", "string", "description", "协作目标摘要")),
                "required", List.of("teamName"),
                "additionalProperties", false);
    }

    @Override
    public boolean readOnly() {
        return false;
    }

    @Override
    public ToolExecutionResult execute(JsonNode arguments) {
        String name = text(arguments, "teamName");
        if (name.isBlank()) {
            return ToolExecutionResult.error("teamName 不能为空");
        }
        try {
            Team team = manager.create(name, text(arguments, "description"));
            return ToolExecutionResult.ok("""
                    {"teamName":"%s","backend":"%s","configPath":"%s"}"""
                    .formatted(escape(team.name()), team.backend().wireValue(), escape(team.configPath().toString())));
        } catch (IOException | IllegalArgumentException exception) {
            return ToolExecutionResult.error("创建 Team 失败：" + message(exception));
        }
    }

    private static String text(JsonNode arguments, String field) {
        JsonNode value = arguments.get(field);
        return value != null && value.isTextual() ? value.asText().strip() : "";
    }

    private static String escape(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String message(Exception exception) {
        return exception.getMessage() == null ? "未知错误" : exception.getMessage();
    }
}
