package com.mewcode.mcp;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolExecutionResult;
import io.modelcontextprotocol.spec.McpSchema;

import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Pattern;

/** 将远端 MCP 工具适配到 MewCode 的统一 Tool 抽象。 */
final class McpTool implements Tool {
    private static final Pattern VALID_NAME = Pattern.compile("^[A-Za-z0-9_-]+$");
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ConcurrentHashMap<String, Boolean> NON_TEXT_WARNED = new ConcurrentHashMap<>();

    private final String fullName;
    private final String remoteName;
    private final String description;
    private final Map<String, Object> schema;
    private final boolean readOnly;
    private final McpSession session;
    private final Duration timeout;

    private McpTool(
            String fullName,
            String remoteName,
            String description,
            Map<String, Object> schema,
            boolean readOnly,
            McpSession session,
            Duration timeout) {
        this.fullName = fullName;
        this.remoteName = remoteName;
        this.description = description;
        this.schema = Map.copyOf(schema);
        this.readOnly = readOnly;
        this.session = session;
        this.timeout = timeout;
    }

    static Optional<McpTool> adaptTool(String serverName, McpSchema.Tool tool, McpSession session) {
        return adaptTool(serverName, tool, session, Duration.ofSeconds(30));
    }

    static Optional<McpTool> adaptTool(
            String serverName,
            McpSchema.Tool tool,
            McpSession session,
            Duration timeout) {
        String fullName = "mcp__" + serverName + "__" + tool.name();
        if (!VALID_NAME.matcher(fullName).matches()) {
            warn("跳过工具 %s：名称包含非法字符".formatted(fullName));
            return Optional.empty();
        }
        String description = tool.description();
        if (description == null || description.isBlank()) {
            description = "来自 MCP server %s 的工具 %s".formatted(serverName, tool.name());
        }
        Map<String, Object> schema = tool.inputSchema() == null || tool.inputSchema().isEmpty()
                ? Map.of("type", "object")
                : new LinkedHashMap<>(tool.inputSchema());
        boolean readOnly = tool.annotations() != null && Boolean.TRUE.equals(tool.annotations().readOnlyHint());
        return Optional.of(new McpTool(
                fullName,
                tool.name(),
                description,
                schema,
                readOnly,
                session,
                timeout));
    }

    @Override
    public String name() {
        return fullName;
    }

    @Override
    public String description() {
        return description;
    }

    @Override
    public Map<String, Object> schema() {
        return schema;
    }

    @Override
    public boolean readOnly() {
        return readOnly;
    }

    @Override
    public ToolExecutionResult execute(JsonNode arguments) {
        Map<String, Object> values;
        try {
            values = arguments == null || arguments.isNull()
                    ? Map.of()
                    : JSON.convertValue(arguments, new TypeReference<>() {
                    });
        } catch (IllegalArgumentException exception) {
            return ToolExecutionResult.error("MCP 工具参数解析失败：" + safeMessage(exception));
        }

        try (ExecutorService executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            Future<McpSchema.CallToolResult> future = executor.submit(() -> {
                try {
                    return session.callTool(remoteName, values);
                } catch (Exception exception) {
                    throw new McpCallException(exception);
                }
            });
            try {
                return collect(future.get(timeout.toMillis(), TimeUnit.MILLISECONDS));
            } catch (TimeoutException exception) {
                future.cancel(true);
                return ToolExecutionResult.error("MCP 工具调用超时");
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return ToolExecutionResult.error("MCP 工具调用被中断");
        } catch (ExecutionException exception) {
            return ToolExecutionResult.error("MCP 工具调用失败：" + safeMessage(rootCause(exception)));
        } catch (RuntimeException exception) {
            return ToolExecutionResult.error("MCP 工具调用失败：" + safeMessage(exception));
        }
    }

    private ToolExecutionResult collect(McpSchema.CallToolResult result) {
        StringBuilder text = new StringBuilder();
        if (result.content() != null) {
            for (McpSchema.Content content : result.content()) {
                if (content instanceof McpSchema.TextContent block) {
                    if (!text.isEmpty()) {
                        text.append('\n');
                    }
                    text.append(block.text());
                } else if (NON_TEXT_WARNED.putIfAbsent(fullName, Boolean.TRUE) == null) {
                    warn("工具 %s 返回了非文本内容，已丢弃".formatted(fullName));
                }
            }
        }
        return new ToolExecutionResult(text.toString(), Boolean.TRUE.equals(result.isError()));
    }

    private static Throwable rootCause(ExecutionException exception) {
        Throwable cause = exception.getCause();
        return cause instanceof McpCallException wrapped && wrapped.getCause() != null
                ? wrapped.getCause()
                : cause == null ? exception : cause;
    }

    private static String safeMessage(Throwable throwable) {
        String message = throwable.getMessage();
        return message == null || message.isBlank() ? "未知错误" : message;
    }

    private static void warn(String message) {
        System.err.println("[mcp] warn: " + message);
    }

    private static final class McpCallException extends RuntimeException {
        private McpCallException(Exception cause) {
            super(cause);
        }
    }
}
