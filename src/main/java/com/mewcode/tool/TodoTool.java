package com.mewcode.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.mewcode.compact.state.SessionContext;
import com.mewcode.todo.TodoItem;
import com.mewcode.todo.TodoStore;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 在当前 session 内新增、列出和完成待办。 */
final class TodoTool implements Tool {
    @Override
    public String name() {
        return "todo";
    }

    @Override
    public String description() {
        return "管理当前会话的待办事项。action 可为 add、list 或 complete；不同会话的待办相互隔离。";
    }

    @Override
    public Map<String, Object> schema() {
        Map<String, Object> properties = new LinkedHashMap<>();
        properties.put("action", Map.of(
                "type", "string",
                "enum", List.of("add", "list", "complete"),
                "description", "待办操作类型"));
        properties.put("content", Map.of("type", "string", "description", "新增待办时的内容"));
        properties.put("id", Map.of("type", "string", "description", "完成待办时的 ID"));
        return Map.of(
                "type", "object",
                "properties", properties,
                "required", List.of("action"),
                "additionalProperties", false);
    }

    @Override
    public boolean readOnly() {
        return false;
    }

    @Override
    public ToolExecutionResult execute(JsonNode arguments) {
        try {
            SessionContext session = ToolContext.current().session()
                    .orElseThrow(() -> new IllegalArgumentException("待办工具缺少当前会话上下文"));
            TodoStore store = new TodoStore(session.sessionDirectory());
            String action = ToolSupport.requiredText(arguments, "action").toLowerCase(Locale.ROOT);
            return switch (action) {
                case "add" -> result("add", store.add(ToolSupport.requiredText(arguments, "content")));
                case "list" -> listResult(store.list());
                case "complete" -> complete(store, ToolSupport.requiredText(arguments, "id"));
                default -> ToolExecutionResult.error("未知待办操作：" + action);
            };
        } catch (IllegalArgumentException exception) {
            return ToolExecutionResult.error(exception.getMessage());
        } catch (IOException exception) {
            return ToolExecutionResult.error("待办存储失败：" + safeMessage(exception));
        } catch (Exception exception) {
            return ToolExecutionResult.error("待办操作失败：" + safeMessage(exception));
        }
    }

    private static ToolExecutionResult complete(TodoStore store, String id) throws IOException {
        return store.complete(id)
                .<ToolExecutionResult>map(item -> result("complete", item))
                .orElseGet(() -> ToolExecutionResult.error("未找到待办：" + id));
    }

    private static ToolExecutionResult result(String action, TodoItem item) {
        return json(Map.of("action", action, "todo", item));
    }

    private static ToolExecutionResult listResult(List<TodoItem> todos) {
        return json(Map.of("action", "list", "todos", todos));
    }

    private static ToolExecutionResult json(Map<String, Object> value) {
        try {
            return ToolExecutionResult.ok(ToolSupport.JSON.writeValueAsString(value));
        } catch (Exception exception) {
            return ToolExecutionResult.error("待办结果序列化失败：" + safeMessage(exception));
        }
    }

    private static String safeMessage(Exception exception) {
        return exception.getMessage() == null ? "未知错误" : exception.getMessage();
    }
}
