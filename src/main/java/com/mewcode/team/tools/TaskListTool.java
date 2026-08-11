package com.mewcode.team.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mewcode.task.BackgroundTask;
import com.mewcode.team.Team;
import com.mewcode.team.TeamManager;
import com.mewcode.team.tasks.Filter;
import com.mewcode.team.tasks.Status;
import com.mewcode.team.tasks.Store;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolExecutionResult;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 列出当前 Team 的共享任务，包含依赖就绪状态。 */
public final class TaskListTool implements Tool {
    private final TeamManager manager;

    public TaskListTool(TeamManager manager) {
        this.manager = manager;
    }

    @Override
    public String name() {
        return "TaskList";
    }

    @Override
    public String description() {
        return "列出当前 Team 的共享任务及其依赖就绪状态。";
    }

    @Override
    public Map<String, Object> schema() {
        return Map.of(
                "type", "object",
                "properties", Map.of(
                        "status", Map.of(
                                "type", "string",
                                "enum", List.of("pending", "in_progress", "completed", "blocked"))),
                "additionalProperties", false);
    }

    @Override
    public boolean readOnly() {
        return true;
    }

    @Override
    public ToolExecutionResult execute(JsonNode arguments) {
        if (com.mewcode.tool.ToolContext.current().teammate().isEmpty()) {
            return executeBackground();
        }
        try {
            Team team = TeamToolSupport.requireTeammateTeam(manager);
            String statusText = TeamToolSupport.text(arguments, "status");
            Optional<Status> status = statusText.isBlank()
                    ? Optional.empty()
                    : Optional.of(Status.fromWire(statusText));
            return ToolExecutionResult.ok(TeamToolSupport.taskViewsJson(
                    new Store(team.tasksPath()).list(new Filter(status))).toString());
        } catch (Exception exception) {
            return ToolExecutionResult.error("列出 Team 任务失败：" + message(exception));
        }
    }

    private ToolExecutionResult executeBackground() {
        ArrayNode output = TeamToolSupport.JSON.createArrayNode();
        for (BackgroundTask task : manager.taskManager().list()) {
            ObjectNode item = output.addObject();
            item.put("id", task.id());
            item.put("name", task.name());
            item.put("status", task.status().name().toLowerCase(java.util.Locale.ROOT));
            item.put("tool_count", task.toolCount());
            item.put("last_activity", task.lastActivity());
        }
        return ToolExecutionResult.ok(output.toString());
    }

    private static String message(Exception exception) {
        return exception.getMessage() == null ? "未知错误" : exception.getMessage();
    }
}
