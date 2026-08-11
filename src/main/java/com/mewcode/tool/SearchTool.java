package com.mewcode.tool;

import com.fasterxml.jackson.databind.JsonNode;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/** 使用内置资料集提供稳定的离线搜索结果。 */
final class SearchTool implements Tool {
    private static final List<Entry> ENTRIES = List.of(
            new Entry("MewCode", "Java 实现的终端 AI 编程助手，提供自研 Agent Runtime 与工具调用能力。", "builtin://mewcode"),
            new Entry("Agent Runtime", "通过模型响应、工具执行与结果回灌组成受最大轮次保护的多轮循环。", "builtin://agent-runtime"),
            new Entry("会话", "每个会话独立保存对话记录、工具结果和会话级状态，可恢复继续追问。", "builtin://sessions"));

    @Override
    public String name() {
        return "search";
    }

    @Override
    public String description() {
        return "在内置资料集中搜索关键词，返回稳定的模拟搜索结果。该工具不访问互联网。";
    }

    @Override
    public Map<String, Object> schema() {
        return ToolSupport.objectSchema(Map.of("query", "要搜索的关键词"), List.of("query"));
    }

    @Override
    public boolean readOnly() {
        return true;
    }

    @Override
    public ToolExecutionResult execute(JsonNode arguments) {
        try {
            String query = ToolSupport.requiredText(arguments, "query").strip();
            String normalized = query.toLowerCase(Locale.ROOT);
            List<Entry> matches = ENTRIES.stream()
                    .filter(entry -> entry.title().toLowerCase(Locale.ROOT).contains(normalized)
                            || entry.summary().toLowerCase(Locale.ROOT).contains(normalized))
                    .toList();
            return ToolExecutionResult.ok(ToolSupport.JSON.writeValueAsString(Map.of(
                    "query", query,
                    "results", matches)));
        } catch (IllegalArgumentException exception) {
            return ToolExecutionResult.error(exception.getMessage());
        } catch (Exception exception) {
            return ToolExecutionResult.error("模拟搜索失败：" + safeMessage(exception));
        }
    }

    private static String safeMessage(Exception exception) {
        return exception.getMessage() == null ? "未知错误" : exception.getMessage();
    }

    private record Entry(String title, String summary, String source) {
    }
}
