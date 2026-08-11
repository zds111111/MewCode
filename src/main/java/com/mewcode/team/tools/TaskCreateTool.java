package com.mewcode.team.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mewcode.team.Team;
import com.mewcode.team.TeamManager;
import com.mewcode.team.tasks.Patch;
import com.mewcode.team.tasks.Status;
import com.mewcode.team.tasks.Store;
import com.mewcode.team.tasks.Task;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolExecutionResult;

import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 在当前 Team 的共享任务列表中创建任务。 */
public final class TaskCreateTool implements Tool {
    private final TeamManager manager;

    public TaskCreateTool(TeamManager manager) {
        this.manager = manager;
    }

    @Override
    public String name() {
        return "TaskCreate";
    }

    @Override
    public String description() {
        return "在当前 Team 的共享任务列表中创建任务。";
    }

    @Override
    public Map<String, Object> schema() {
        return Map.of(
                "type", "object",
                "properties", Map.of(
                        "title", Map.of("type", "string"),
                        "description", Map.of("type", "string"),
                        "assignee", Map.of("type", "string"),
                        "blockedBy", Map.of("type", "array", "items", Map.of("type", "string"))),
                "required", List.of("title"),
                "additionalProperties", false);
    }

    @Override
    public boolean readOnly() {
        return false;
    }

    @Override
    public ToolExecutionResult execute(JsonNode arguments) {
        String title = TeamToolSupport.text(arguments, "title");
        if (title.isBlank()) {
            return ToolExecutionResult.error("title 不能为空");
        }
        try {
            Team team = TeamToolSupport.requireTeammateTeam(manager);
            Store store = new Store(team.tasksPath());
            String taskId = store.create(new Task(
                    "",
                    title,
                    TeamToolSupport.text(arguments, "description"),
                    Status.PENDING,
                    TeamToolSupport.text(arguments, "assignee"),
                    List.of(),
                    List.of(),
                    0,
                    0));
            List<String> blockedBy = TeamToolSupport.strings(arguments, "blockedBy");
            if (!blockedBy.isEmpty()) {
                store.update(taskId, new Patch(
                        Optional.empty(),
                        Optional.empty(),
                        Optional.empty(),
                        Optional.empty(),
                        List.of(),
                        blockedBy,
                        List.of(),
                        List.of()));
            }
            ObjectNode result = TeamToolSupport.JSON.createObjectNode();
            result.put("taskId", taskId);
            return ToolExecutionResult.ok(result.toString());
        } catch (Exception exception) {
            return ToolExecutionResult.error("创建 Team 任务失败：" + message(exception));
        }
    }

    private static String message(Exception exception) {
        return exception.getMessage() == null ? "未知错误" : exception.getMessage();
    }
}
