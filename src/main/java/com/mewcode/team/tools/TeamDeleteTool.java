package com.mewcode.team.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.mewcode.team.TeamException;
import com.mewcode.team.TeamManager;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolExecutionResult;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/** 删除一个 Team 及其已登记资源。 */
public final class TeamDeleteTool implements Tool {
    private final TeamManager manager;

    public TeamDeleteTool(TeamManager manager) {
        this.manager = manager;
    }

    @Override
    public String name() {
        return "TeamDelete";
    }

    @Override
    public String description() {
        return "删除 Team。默认拒绝删除仍有活动成员的 Team。";
    }

    @Override
    public Map<String, Object> schema() {
        return Map.of(
                "type", "object",
                "properties", Map.of(
                        "teamName", Map.of("type", "string"),
                        "force", Map.of("type", "boolean")),
                "required", List.of("teamName"),
                "additionalProperties", false);
    }

    @Override
    public boolean readOnly() {
        return false;
    }

    @Override
    public ToolExecutionResult execute(JsonNode arguments) {
        JsonNode name = arguments.get("teamName");
        if (name == null || !name.isTextual() || name.asText().isBlank()) {
            return ToolExecutionResult.error("teamName 不能为空");
        }
        try {
            manager.delete(name.asText(), arguments.path("force").asBoolean(false));
            return ToolExecutionResult.ok("{\"deleted\":true}");
        } catch (IOException | TeamException exception) {
            return ToolExecutionResult.error("删除 Team 失败：" + message(exception));
        }
    }

    private static String message(Exception exception) {
        return exception.getMessage() == null ? "未知错误" : exception.getMessage();
    }
}
