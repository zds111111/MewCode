package com.mewcode.task;

import com.mewcode.agent.Agent;
import com.mewcode.agent.AgentEvent;
import com.mewcode.agent.ApprovalRequest;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.team.registry.AgentNameRegistry;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.CancellationException;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/** 线程安全地管理后台子 Agent，完成后向 doneQueue 投递任务 ID。 */
public final class Manager {
    private final Object lock = new Object();
    private final Map<String, BackgroundTask> tasks = new LinkedHashMap<>();
    private final Map<String, String> names = new LinkedHashMap<>();
    private final BlockingQueue<String> doneQueue = new LinkedBlockingQueue<>(32);
    private final BlockingQueue<ApprovalRequest> approvalQueue = new LinkedBlockingQueue<>(32);
    private final AtomicLong sequence = new AtomicLong();
    private final List<Consumer<String>> taskDoneCallbacks = new ArrayList<>();
    private volatile AgentNameRegistry nameRegistry;

    public String launch(Agent agent, ConversationManager conversation, String name, String task) {
        return launch(agent, conversation, name, task, task);
    }

    /** initialTask 用于展示，runTask 为空时表示会话已预先写入用户消息。 */
    public String launch(
            Agent agent,
            ConversationManager conversation,
            String name,
            String initialTask,
            String runTask) {
        String id = "task_%08x".formatted(sequence.incrementAndGet());
        BackgroundTask background = new BackgroundTask(
                id, name, agent, conversation, initialTask, new AtomicBoolean());
        register(background);
        run(background, runTask);
        return id;
    }

    /**
     * 接管一个已经在前台运行的子 Agent。不会再次调用 runToCompletion。
     */
    public String adoptRunning(
            Agent agent,
            ConversationManager conversation,
            String name,
            String initialTask,
            AtomicBoolean cancelFlag,
            Future<String> running,
            BlockingQueue<AgentEvent> events) {
        String id = "task_%08x".formatted(sequence.incrementAndGet());
        BackgroundTask background = new BackgroundTask(
                id, name, agent, conversation, initialTask,
                cancelFlag == null ? new AtomicBoolean() : cancelFlag);
        register(background);
        Thread.ofVirtual().name("mewcode-adopt-" + id).start(() -> {
            Thread collector = Thread.ofVirtual().name("mewcode-task-events-" + id)
                    .start(() -> collectEvents(background, events));
            try {
                background.result = running.get();
                background.status = background.cancelFlag.get() ? Status.CANCELLED : Status.COMPLETED;
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                background.status = Status.CANCELLED;
            } catch (ExecutionException exception) {
                if (exception.getCause() instanceof CancellationException) {
                    background.status = Status.CANCELLED;
                } else {
                    background.error = exception.getCause();
                    background.status = Status.FAILED;
                }
            } catch (CancellationException exception) {
                background.status = Status.CANCELLED;
            } catch (Throwable throwable) {
                background.error = throwable;
                background.status = Status.FAILED;
            } finally {
                complete(background, collector);
            }
        });
        return id;
    }

    public Optional<BackgroundTask> get(String id) {
        synchronized (lock) {
            return Optional.ofNullable(tasks.get(id));
        }
    }

    public Optional<BackgroundTask> getByName(String name) {
        synchronized (lock) {
            String id = resolveNameLocked(name);
            return Optional.ofNullable(id == null ? null : tasks.get(id));
        }
    }

    public List<BackgroundTask> list() {
        synchronized (lock) {
            return tasks.values().stream()
                    .sorted(Comparator.comparing(BackgroundTask::startTime))
                    .toList();
        }
    }

    public boolean stop(String id) {
        Optional<BackgroundTask> task = get(id);
        task.ifPresent(value -> value.cancelFlag.set(true));
        return task.isPresent();
    }

    public String sendMessage(String name, String message) {
        BackgroundTask task;
        synchronized (lock) {
            String id = resolveNameLocked(name);
            task = id == null ? null : tasks.get(id);
        }
        if (task == null) {
            throw new IllegalArgumentException("未找到名称为 " + name + " 的后台任务");
        }
        if (task.status != Status.COMPLETED) {
            throw new IllegalStateException("后台任务尚未完成，不能发送续派消息");
        }
        task.status = Status.RUNNING;
        task.result = "";
        task.error = null;
        task.endTime = null;
        task.cancelFlag.set(false);
        run(task, message);
        return task.id();
    }

    public void setNameRegistry(AgentNameRegistry registry) {
        nameRegistry = registry;
    }

    public void onTaskDone(Consumer<String> callback) {
        if (callback == null) {
            return;
        }
        synchronized (lock) {
            taskDoneCallbacks.add(callback);
        }
    }

    public BlockingQueue<String> doneQueue() {
        return doneQueue;
    }

    /** 后台子 Agent 的审批请求，由 TUI 消费并写回请求自带的响应队列。 */
    public BlockingQueue<ApprovalRequest> approvalQueue() {
        return approvalQueue;
    }

    private void run(BackgroundTask task, String text) {
        Thread.ofVirtual().name("mewcode-task-" + task.id()).start(() -> {
            BlockingQueue<AgentEvent> events = new LinkedBlockingQueue<>();
            Thread collector = Thread.ofVirtual().name("mewcode-task-events-" + task.id()).start(
                    () -> collectEvents(task, events));
            try {
                task.result = task.agent.runToCompletion(task.cancelFlag, task.conversation, text, events);
                task.status = task.cancelFlag.get() ? Status.CANCELLED : Status.COMPLETED;
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                task.status = Status.CANCELLED;
            } catch (CancellationException exception) {
                task.status = Status.CANCELLED;
            } catch (Throwable throwable) {
                task.error = throwable;
                task.status = Status.FAILED;
            } finally {
                complete(task, collector);
            }
        });
    }

    private void register(BackgroundTask background) {
        synchronized (lock) {
            tasks.put(background.id(), background);
            if (!background.name().isBlank()) {
                names.put(background.name(), background.id());
                AgentNameRegistry registry = nameRegistry;
                if (registry != null) {
                    registry.register(background.name(), background.id());
                }
            }
        }
    }

    private void complete(BackgroundTask task, Thread collector) {
        task.endTime = Instant.now();
        collector.interrupt();
        if (!doneQueue.offer(task.id())) {
            System.err.println("task manager: 完成通知队列已满，忽略 " + task.id());
        }
        List<Consumer<String>> callbacks;
        synchronized (lock) {
            callbacks = List.copyOf(taskDoneCallbacks);
        }
        for (Consumer<String> callback : callbacks) {
            try {
                callback.accept(task.id());
            } catch (RuntimeException exception) {
                System.err.println("task manager: 完成回调失败：" + safeMessage(exception));
            }
        }
    }

    private void collectEvents(BackgroundTask task, BlockingQueue<AgentEvent> events) {
        try {
            while (!Thread.currentThread().isInterrupted()) {
                AgentEvent event = events.take();
                if (event instanceof AgentEvent.ToolStarted started) {
                    task.toolCount.incrementAndGet();
                    task.lastActivity = started.name();
                } else if (event instanceof AgentEvent.UsageReported reported) {
                    task.usage = task.usage.plus(reported.usage());
                } else if (event instanceof AgentEvent.Approval approval) {
                    if (!approvalQueue.offer(approval.request())) {
                        approval.request().respond().offer(com.mewcode.permission.Outcome.DENY_ONCE);
                        System.err.println("task manager: 审批队列已满，拒绝本次后台工具调用");
                    }
                } else if (event instanceof AgentEvent.Done) {
                    return;
                }
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    private String resolveNameLocked(String name) {
        AgentNameRegistry registry = nameRegistry;
        if (registry != null) {
            Optional<String> resolved = registry.resolve(name);
            if (resolved.isPresent()) {
                return resolved.get();
            }
        }
        return names.get(name);
    }

    private static String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? "未知错误" : message;
    }
}
