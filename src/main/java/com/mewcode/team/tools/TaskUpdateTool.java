package com.mewcode.team.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.mewcode.team.Team;
import com.mewcode.team.TeamManager;
import com.mewcode.team.tasks.Patch;
import com.mewcode.team.tasks.Status;
import com.mewcode.team.tasks.Store;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolExecutionResult;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 更新当前 Team 共享任务的字段和依赖关系。 */
public final class TaskUpdateTool implements Tool {
    private final TeamManager manager;

    public TaskUpdateTool(TeamManager manager) {
        this.manager = manager;
    }

    @Override
    public String name() {
        return "TaskUpdate";
    }

    @Override
    public String description() {
        return "更新当前 Team 的任务字段、状态或依赖关系。";
    }

    @Override
    public Map<String, Object> schema() {
        Map<String, Object> stringArray = Map.of("type", "array", "items", Map.of("type", "string"));
        return Map.of(
                "type", "object",
                "properties", Map.of(
                        "taskId", Map.of("type", "string"),
                        "title", Map.of("type", "string"),
                        "description", Map.of("type", "string"),
                        "status", Map.of(
                                "type", "string",
                                "enum", List.of("pending", "in_progress", "completed", "blocked")),
                        "assignee", Map.of("type", "string"),
                        "addBlocks", stringArray,
                        "addBlockedBy", stringArray,
                        "removeBlocks", stringArray,
                        "removeBlockedBy", stringArray),
                "required", List.of("taskId"),
                "additionalProperties", false);
    }

    @Override
    public boolean readOnly() {
        return false;
    }

    @Override
    public ToolExecutionResult execute(JsonNode arguments) {
        String taskId = TeamToolSupport.text(arguments, "taskId");
        if (taskId.isBlank()) {
            return ToolExecutionResult.error("taskId 不能为空");
        }
        try {
            Team team = TeamToolSupport.requireTeammateTeam(manager);
            new Store(team.tasksPath()).update(taskId, new Patch(
                    optionalText(arguments, "title"),
                    optionalText(arguments, "description"),
                    optionalStatus(arguments),
                    optionalText(arguments, "assignee"),
                    TeamToolSupport.strings(arguments, "addBlocks"),
                    TeamToolSupport.strings(arguments, "addBlockedBy"),
                    TeamToolSupport.strings(arguments, "removeBlocks"),
                    TeamToolSupport.strings(arguments, "removeBlockedBy")));
            return ToolExecutionResult.ok("{\"updated\":true}");
        } catch (Exception exception) {
            return ToolExecutionResult.error("更新 Team 任务失败：" + message(exception));
        }
    }

    private static Optional<String> optionalText(JsonNode arguments, String field) {
        return arguments.has(field) && !arguments.get(field).isNull()
                ? Optional.of(TeamToolSupport.text(arguments, field))
                : Optional.empty();
    }

    private static Optional<Status> optionalStatus(JsonNode arguments) {
        String value = TeamToolSupport.text(arguments, "status");
        return value.isBlank() ? Optional.empty() : Optional.of(Status.fromWire(value));
    }

    private static String message(Exception exception) {
        return exception.getMessage() == null ? "未知错误" : exception.getMessage();
    }
}
