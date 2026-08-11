package com.mewcode.agent;

import com.mewcode.conversation.ConversationManager;
import com.mewcode.tool.ToolContext;
import com.mewcode.tool.ToolExecutionResult;
import com.mewcode.worktree.AutoCleanupReport;
import com.mewcode.worktree.Worktree;
import com.mewcode.worktree.WorktreeManager;
import com.mewcode.worktree.WorktreeNaming;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** 在独立 Worktree 中前台执行一个 SubAgent。 */
final class AgentWorktreeRunner {
    private final WorktreeManager manager;

    AgentWorktreeRunner(WorktreeManager manager) {
        this.manager = manager;
    }

    ToolExecutionResult run(
            Agent owner,
            Agent child,
            ConversationManager conversation,
            String task) {
        String name = WorktreeNaming.randomAgentName();
        Worktree worktree;
        try {
            worktree = manager.create(name, "HEAD", false);
        } catch (IOException exception) {
            return ToolExecutionResult.error("创建 SubAgent Worktree 失败：" + safeMessage(exception));
        }
        child.setToolContext(owner.toolContext().withCwd(worktree.path()));
        BlockingQueue<AgentEvent> childEvents = new LinkedBlockingQueue<>();
        BlockingQueue<AgentEvent> parentEvents = Agent.currentToolEvents();
        AtomicBoolean cancel = new AtomicBoolean();
        AtomicReference<String> result = new AtomicReference<>();
        AtomicReference<String> failure = new AtomicReference<>();
        try {
            Thread running = Thread.ofVirtual().name("mewcode-worktree-subagent").start(() -> {
                try {
                    result.set(child.runToCompletion(
                            cancel,
                            conversation,
                            buildWorktreeNotice(owner.toolContext().resolvePath(""), worktree.path()) + "\n\n" + task,
                            childEvents));
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    failure.set("子 Agent 已中断");
                } catch (Exception exception) {
                    failure.set(safeMessage(exception));
                }
            });
            while (running.isAlive() || !childEvents.isEmpty()) {
                AgentEvent event = childEvents.poll(100, TimeUnit.MILLISECONDS);
                if (event != null && parentEvents != null && !(event instanceof AgentEvent.Done)) {
                    parentEvents.offer(event);
                }
            }
            if (failure.get() != null) {
                return ToolExecutionResult.error(withCleanupText(name, failure.get()));
            }
            return result.get() == null
                    ? ToolExecutionResult.error(withCleanupText(name, "子 Agent 未返回结果"))
                    : withCleanup(name, result.get());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            cancel.set(true);
            return ToolExecutionResult.error(withCleanupText(name, "子 Agent 已中断"));
        }
    }

    static String buildWorktreeNotice(Path parentCwd, Path worktreePath) {
        return """
                <worktree-context>
                你当前在一个独立的 Git Worktree 副本中工作，与父 Agent 隔离。
                - 父目录: %s
                - 你的工作目录: %s
                - 父 Agent 提到的绝对路径基于父目录，需要替换此前缀后再读写。
                - 编辑文件前，必须先在本地 Worktree 重新使用 read_file 读取一次。
                </worktree-context>""".formatted(parentCwd, worktreePath);
    }

    private ToolExecutionResult withCleanup(String name, String text) {
        return ToolExecutionResult.ok(withCleanupText(name, text));
    }

    private String withCleanupText(String name, String text) {
        try {
            AutoCleanupReport report = manager.autoCleanup(name);
            return report.kept()
                    ? text + "\n[Worktree 保留: " + report.path() + "，分支 " + report.branch() + "]"
                    : text;
        } catch (IOException exception) {
            return text + "\n[Worktree 自动清理失败: " + safeMessage(exception) + "]";
        }
    }

    private static String safeMessage(Exception exception) {
        return exception.getMessage() == null || exception.getMessage().isBlank()
                ? "未知错误"
                : exception.getMessage();
    }

}
