package com.mewcode.task;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolExecutionResult;
import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;
import java.util.Map;

/** 列出后台任务的系统工具。 */
public final class TaskListTool implements Tool {
    private static final ObjectMapper JSON = new ObjectMapper();
    private final Manager manager;

    public TaskListTool(Manager manager) { this.manager = manager; }
    @Override public String name() { return "TaskList"; }
    @Override public String description() { return "列出后台子 Agent 任务及其状态。"; }
    @Override public Map<String, Object> schema() { return Map.of("type", "object", "properties", Map.of()); }
    @Override public boolean readOnly() { return true; }
    @Override public ToolExecutionResult execute(JsonNode arguments) {
        ArrayNode output = JSON.createArrayNode();
        for (BackgroundTask task : manager.list()) {
            ObjectNode item = output.addObject();
            item.put("id", task.id());
            item.put("name", task.name());
            item.put("status", task.status().name().toLowerCase());
            item.put("tool_count", task.toolCount());
            item.put("last_activity", task.lastActivity());
        }
        return ToolExecutionResult.ok(output.toString());
    }
}
