package com.mewcode.mcp;

import com.mewcode.tool.Tool;
import io.modelcontextprotocol.spec.McpSchema;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/** 管理 MCP server 的并发启动、工具快照和退出关闭。 */
public final class McpManager implements AutoCloseable {
    private static final Duration START_TIMEOUT = Duration.ofSeconds(30);
    private static final Duration CLOSE_TIMEOUT = Duration.ofSeconds(5);

    private final Object lock = new Object();
    private final List<McpSession> sessions = new ArrayList<>();
    private final List<Tool> tools = new ArrayList<>();
    private final Duration closeTimeout;
    private boolean closed;

    private McpManager(Duration closeTimeout) {
        this.closeTimeout = closeTimeout;
    }

    public static McpManager start(McpConfig config, String version) {
        return start(
                config,
                version,
                new SdkMcpSessionFactory(START_TIMEOUT),
                START_TIMEOUT,
                CLOSE_TIMEOUT);
    }

    static McpManager start(
            McpConfig config,
            String version,
            McpSessionFactory factory,
            Duration startTimeout,
            Duration closeTimeout) {
        McpManager manager = new McpManager(closeTimeout);
        if (config.servers().isEmpty()) {
            return manager;
        }

        ExecutorService executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
        try {
            List<PendingConnection> pending = new ArrayList<>();
            for (Map.Entry<String, ServerConfig> entry : config.servers().entrySet()) {
                long startedAt = System.nanoTime();
                Future<McpSessionFactory.ConnectedServer> future = executor.submit(
                        () -> factory.connect(entry.getKey(), entry.getValue(), version));
                pending.add(new PendingConnection(entry.getKey(), future, startedAt));
            }

            for (PendingConnection connection : pending) {
                long remainingNanos = startTimeout.toNanos() - (System.nanoTime() - connection.startedAt());
                if (remainingNanos <= 0) {
                    connection.future().cancel(true);
                    warn("跳过 server %s：连接超时".formatted(connection.name()));
                    continue;
                }
                try {
                    McpSessionFactory.ConnectedServer connected = connection.future().get(
                            remainingNanos,
                            TimeUnit.NANOSECONDS);
                    manager.addConnected(connection.name(), connected);
                    System.err.println("[mcp] 已连接 server %s，发现 %d 个工具"
                            .formatted(connection.name(), connected.tools().size()));
                } catch (TimeoutException exception) {
                    connection.future().cancel(true);
                    warn("跳过 server %s：连接超时".formatted(connection.name()));
                } catch (Exception exception) {
                    warn("跳过 server %s：%s".formatted(connection.name(), safeMessage(exception)));
                }
            }
        } finally {
            executor.shutdownNow();
        }
        manager.sortTools();
        return manager;
    }

    public List<Tool> tools() {
        synchronized (lock) {
            return List.copyOf(tools);
        }
    }

    private void addConnected(String name, McpSessionFactory.ConnectedServer connected) {
        Map<String, Tool> adapted = new LinkedHashMap<>();
        for (McpSchema.Tool remote : connected.tools()) {
            McpTool.adaptTool(name, remote, connected.session()).ifPresent(tool -> {
                Tool previous = adapted.put(tool.name(), tool);
                if (previous != null) {
                    warn("server %s 重复声明工具 %s，使用最后一个定义".formatted(name, tool.name()));
                }
            });
        }
        synchronized (lock) {
            if (closed) {
                closeQuietly(connected.session());
                return;
            }
            sessions.add(connected.session());
            tools.addAll(adapted.values());
        }
    }

    private void sortTools() {
        synchronized (lock) {
            tools.sort(Comparator.comparing(Tool::name));
        }
    }

    @Override
    public void close() {
        List<McpSession> toClose;
        synchronized (lock) {
            if (closed) {
                return;
            }
            closed = true;
            toClose = List.copyOf(sessions);
            sessions.clear();
        }
        if (toClose.isEmpty()) {
            return;
        }

        ExecutorService executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor();
        try {
            List<Future<?>> tasks = new ArrayList<>();
            for (McpSession session : toClose) {
                tasks.add(executor.submit(() -> closeQuietly(session)));
            }
            long deadline = System.nanoTime() + closeTimeout.toNanos();
            for (Future<?> task : tasks) {
                long remainingNanos = deadline - System.nanoTime();
                if (remainingNanos <= 0) {
                    task.cancel(true);
                    continue;
                }
                try {
                    task.get(remainingNanos, TimeUnit.NANOSECONDS);
                } catch (Exception exception) {
                    task.cancel(true);
                }
            }
        } finally {
            executor.shutdownNow();
        }
    }

    private static void closeQuietly(McpSession session) {
        try {
            session.close();
        } catch (Exception exception) {
            warn("关闭 MCP 会话失败：" + safeMessage(exception));
        }
    }

    private static String safeMessage(Exception exception) {
        Throwable cause = exception.getCause();
        String message = (cause == null ? exception : cause).getMessage();
        return message == null || message.isBlank() ? "未知错误" : message;
    }

    private static void warn(String message) {
        System.err.println("[mcp] warn: " + message);
    }

    private record PendingConnection(String name, Future<McpSessionFactory.ConnectedServer> future, long startedAt) {
    }
}
