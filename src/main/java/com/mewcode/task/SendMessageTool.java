package com.mewcode.task;

import com.fasterxml.jackson.databind.JsonNode;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolExecutionResult;

import java.util.List;
import java.util.Map;

/** 给已完成的命名后台任务续派工作的系统工具。 */
public final class SendMessageTool implements Tool {
    private final Manager manager;
    public SendMessageTool(Manager manager) { this.manager = manager; }
    @Override public String name() { return "SendMessage"; }
    @Override public String description() { return "给已完成的命名后台子 Agent 发送续派消息。"; }
    @Override public Map<String, Object> schema() {
        return Map.of("type", "object", "properties", Map.of(
                "name", Map.of("type", "string"), "message", Map.of("type", "string")),
                "required", List.of("name", "message"), "additionalProperties", false);
    }
    @Override public boolean readOnly() { return false; }
    @Override public ToolExecutionResult execute(JsonNode arguments) {
        JsonNode name = arguments.get("name"); JsonNode message = arguments.get("message");
        if (name == null || !name.isTextual() || message == null || !message.isTextual()
                || name.asText().isBlank() || message.asText().isBlank()) return ToolExecutionResult.error("缺少 name 或 message");
        try {
            return ToolExecutionResult.ok("{\"task_id\":\"" + manager.sendMessage(name.asText(), message.asText())
                    + "\",\"status\":\"resumed\"}");
        } catch (IllegalArgumentException | IllegalStateException exception) {
            return ToolExecutionResult.error(exception.getMessage());
        }
    }
}
