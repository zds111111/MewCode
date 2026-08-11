package com.mewcode.tool;

import com.mewcode.llm.ToolDefinition;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * 固定工具集的集中注册与调用入口。
 */
public final class ToolRegistry {
    public static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

    private final List<String> order = new ArrayList<>();
    private final Map<String, Tool> tools = new LinkedHashMap<>();

    public void register(Tool tool) {
        if (tools.containsKey(tool.name())) {
            throw new IllegalArgumentException("重复注册工具：" + tool.name());
        }
        order.add(tool.name());
        tools.put(tool.name(), tool);
    }

    public Optional<Tool> get(String name) {
        return Optional.ofNullable(tools.get(name));
    }

    public List<ToolDefinition> definitions() {
        return order.stream()
                .map(tools::get)
                .map(tool -> new ToolDefinition(tool.name(), tool.description(), tool.schema()))
                .toList();
    }

    public List<ToolDefinition> readOnlyDefinitions() {
        return order.stream()
                .map(tools::get)
                .filter(Tool::readOnly)
                .map(tool -> new ToolDefinition(tool.name(), tool.description(), tool.schema()))
                .toList();
    }

    /** 返回与注册顺序一致的指定工具定义，未知名称会被忽略。 */
    public List<ToolDefinition> definitionsFor(List<String> allowedNames) {
        if (allowedNames == null) {
            return definitions();
        }
        java.util.Set<String> allowed = java.util.Set.copyOf(allowedNames);
        return order.stream()
                .filter(allowed::contains)
                .map(tools::get)
                .map(tool -> new ToolDefinition(tool.name(), tool.description(), tool.schema()))
                .toList();
    }

    /** 当前所有注册工具名称的稳定快照。 */
    public List<String> names() {
        return List.copyOf(order);
    }

    public int count() {
        return tools.size();
    }

    public boolean isReadOnly(String name) {
        return get(name).map(Tool::readOnly).orElse(false);
    }

    public ToolExecutionResult execute(String name, String rawArguments) {
        return execute(name, rawArguments, ToolContext.root());
    }

    public ToolExecutionResult execute(String name, String rawArguments, ToolContext context) {
        Tool tool = tools.get(name);
        if (tool == null) {
            return ToolExecutionResult.error("未知工具：" + name);
        }
        try (ToolContext.Scope ignored = ToolContext.activate(context)) {
            return ToolSupport.redactSecrets(tool.execute(ToolSupport.parseArguments(rawArguments)));
        } catch (Exception exception) {
            String message = exception.getMessage();
            return ToolSupport.redactSecrets(ToolExecutionResult.error("工具参数解析失败："
                    + (message == null || message.isBlank() ? "无效 JSON" : message)));
        }
    }

    public static ToolRegistry createDefault() {
        Path workingDirectory = Path.of("").toAbsolutePath().normalize();
        ToolRegistry registry = new ToolRegistry();
        registry.register(new ReadFileTool());
        registry.register(new WriteFileTool());
        registry.register(new EditFileTool());
        registry.register(new BashTool(DEFAULT_TIMEOUT, workingDirectory));
        registry.register(new GlobTool(workingDirectory));
        registry.register(new GrepTool(workingDirectory));
        registry.register(new CalculatorTool());
        registry.register(new SearchTool());
        registry.register(new WeatherTool());
        registry.register(new TodoTool());
        return registry;
    }
}
