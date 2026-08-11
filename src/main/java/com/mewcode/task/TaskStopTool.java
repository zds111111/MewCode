package com.mewcode.task;

import com.fasterxml.jackson.databind.JsonNode;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolExecutionResult;

import java.util.Map;

/** 请求取消一个后台任务的系统工具。 */
public final class TaskStopTool implements Tool {
    private final Manager manager;
    public TaskStopTool(Manager manager) { this.manager = manager; }
    @Override public String name() { return "TaskStop"; }
    @Override public String description() { return "请求取消一个正在运行的后台任务。"; }
    @Override public Map<String, Object> schema() { return TaskGetTool.schema("task_id", "要停止的任务 ID"); }
    @Override public boolean readOnly() { return false; }
    @Override public ToolExecutionResult execute(JsonNode arguments) {
        JsonNode id = arguments.get("task_id");
        if (id == null || !id.isTextual() || id.asText().isBlank()) return ToolExecutionResult.error("缺少 task_id");
        return manager.stop(id.asText()) ? ToolExecutionResult.ok("{\"status\":\"cancellation_requested\"}")
                : ToolExecutionResult.error("任务不存在：" + id.asText());
    }
}
