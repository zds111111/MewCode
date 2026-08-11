package com.mewcode.team.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mewcode.task.BackgroundTask;
import com.mewcode.team.Team;
import com.mewcode.team.TeamManager;
import com.mewcode.team.tasks.Store;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolExecutionResult;

import java.util.List;
import java.util.Map;

/** 查询当前 Team 共享任务列表中的单个任务。 */
public final class TaskGetTool implements Tool {
    private final TeamManager manager;

    public TaskGetTool(TeamManager manager) {
        this.manager = manager;
    }

    @Override
    public String name() {
        return "TaskGet";
    }

    @Override
    public String description() {
        return "查询当前 Team 共享任务列表中的任务详情。";
    }

    @Override
    public Map<String, Object> schema() {
        return Map.of(
                "type", "object",
                "properties", Map.of(
                        "taskId", Map.of("type", "string"),
                        "task_id", Map.of("type", "string")),
                "additionalProperties", false);
    }

    @Override
    public boolean readOnly() {
        return true;
    }

    @Override
    public ToolExecutionResult execute(JsonNode arguments) {
        if (com.mewcode.tool.ToolContext.current().teammate().isEmpty()) {
            return executeBackground(arguments);
        }
        String taskId = TeamToolSupport.text(arguments, "taskId");
        if (taskId.isBlank()) {
            return ToolExecutionResult.error("taskId 不能为空");
        }
        try {
            Team team = TeamToolSupport.requireTeammateTeam(manager);
            return new Store(team.tasksPath()).get(taskId)
                    .map(task -> ToolExecutionResult.ok(TeamToolSupport.taskJson(task).toString()))
                    .orElseGet(() -> ToolExecutionResult.error("未找到 Team 任务：" + taskId));
        } catch (Exception exception) {
            return ToolExecutionResult.error("读取 Team 任务失败：" + message(exception));
        }
    }

    private ToolExecutionResult executeBackground(JsonNode arguments) {
        String taskId = TeamToolSupport.text(arguments, "task_id");
        if (taskId.isBlank()) {
            return ToolExecutionResult.error("task_id 不能为空");
        }
        return manager.taskManager().get(taskId)
                .map(TaskGetTool::backgroundJson)
                .orElseGet(() -> ToolExecutionResult.error("任务不存在：" + taskId));
    }

    private static ToolExecutionResult backgroundJson(BackgroundTask task) {
        ObjectNode result = TeamToolSupport.JSON.createObjectNode();
        result.put("id", task.id());
        result.put("name", task.name());
        result.put("status", task.status().name().toLowerCase(java.util.Locale.ROOT));
        result.put("result", task.result());
        result.put("tool_count", task.toolCount());
        result.put("last_activity", task.lastActivity());
        result.put("started_at", task.startTime().toString());
        if (task.endTime() != null) {
            result.put("ended_at", task.endTime().toString());
        }
        if (task.error() != null) {
            result.put("error", task.error().getMessage());
        }
        return ToolExecutionResult.ok(result.toString());
    }

    private static String message(Exception exception) {
        return exception.getMessage() == null ? "未知错误" : exception.getMessage();
    }
}
