package com.mewcode.task;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolExecutionResult;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 查询单个后台任务详情的系统工具。 */
public final class TaskGetTool implements Tool {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final Manager manager;
    public TaskGetTool(Manager manager) { this.manager = manager; }
    @Override public String name() { return "TaskGet"; }
    @Override public String description() { return "查询一个后台子 Agent 任务的详细状态和结果。"; }
    @Override public Map<String, Object> schema() { return schema("task_id", "要查询的任务 ID"); }
    @Override public boolean readOnly() { return true; }
    @Override public ToolExecutionResult execute(JsonNode arguments) {
        JsonNode id = arguments.get("task_id");
        if (id == null || !id.isTextual() || id.asText().isBlank()) return ToolExecutionResult.error("缺少 task_id");
        return manager.get(id.asText()).map(TaskGetTool::render)
                .orElseGet(() -> ToolExecutionResult.error("任务不存在：" + id.asText()));
    }
    static ToolExecutionResult render(BackgroundTask task) {
        ObjectNode item = JSON.createObjectNode();
        item.put("id", task.id()); item.put("name", task.name());
        item.put("status", task.status().name().toLowerCase()); item.put("result", task.result());
        item.put("tool_count", task.toolCount()); item.put("last_activity", task.lastActivity());
        item.put("started_at", task.startTime().toString());
        if (task.endTime() != null) item.put("ended_at", task.endTime().toString());
        if (task.error() != null) item.put("error", task.error().getMessage());
        return ToolExecutionResult.ok(item.toString());
    }
    static Map<String, Object> schema(String field, String description) {
        return Map.of("type", "object", "properties", Map.of(field, Map.of("type", "string", "description", description)),
                "required", List.of(field), "additionalProperties", false);
    }
}
