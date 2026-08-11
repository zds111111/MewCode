package com.mewcode.agent;

import com.mewcode.compact.RecoveryState;
import com.mewcode.compact.state.AutoCompactTrackingState;
import com.mewcode.compact.state.ContentReplacementState;
import com.mewcode.compact.state.SessionContext;
import com.mewcode.config.ProtocolDefaults;
import com.mewcode.hook.HookEngine;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.locks.ReentrantLock;

/** 跨 Agent 轮次复用的会话级上下文管理状态。 */
public final class SessionRuntime {
    private final ContentReplacementState replacements;
    private final RecoveryState recovery;
    private final AutoCompactTrackingState autoTracking;
    private volatile SessionContext session;
    private final ReentrantLock anchorLock = new ReentrantLock();
    private final ReentrantLock reminderLock = new ReentrantLock();
    private final List<String> pendingReminders = new ArrayList<>();
    private volatile int contextWindow;
    private volatile HookEngine hookEngine;
    private long usageAnchor;
    private int anchorMessageCount;
    private long turnCount;

    public SessionRuntime(
            ContentReplacementState replacements,
            RecoveryState recovery,
            AutoCompactTrackingState autoTracking,
            SessionContext session,
            int contextWindow) {
        this.replacements = replacements;
        this.recovery = recovery;
        this.autoTracking = autoTracking;
        this.session = session;
        this.contextWindow = contextWindow;
    }

    public static SessionRuntime create(Path workspace, int contextWindow) throws IOException {
        return new SessionRuntime(
                new ContentReplacementState(),
                new RecoveryState(),
                new AutoCompactTrackingState(),
                SessionContext.create(workspace),
                contextWindow);
    }

    public static SessionRuntime createDefault() {
        try {
            return create(Path.of(""), ProtocolDefaults.DEFAULT_ANTHROPIC_CONTEXT_WINDOW);
        } catch (IOException exception) {
            throw new IllegalStateException("无法创建会话目录", exception);
        }
    }

    public ContentReplacementState replacements() {
        return replacements;
    }

    public RecoveryState recovery() {
        return recovery;
    }

    public AutoCompactTrackingState autoTracking() {
        return autoTracking;
    }

    public SessionContext session() {
        return session;
    }

    public void replaceSession(SessionContext session) {
        this.session = session;
        resetAnchor();
    }

    public void resetForNewSession(SessionContext session) {
        replacements.clear();
        recovery.clear();
        autoTracking.clear();
        this.session = session;
        anchorLock.lock();
        try {
            usageAnchor = 0;
            anchorMessageCount = 0;
            turnCount = 0;
        } finally {
            anchorLock.unlock();
        }
        reminderLock.lock();
        try {
            pendingReminders.clear();
        } finally {
            reminderLock.unlock();
        }
        if (hookEngine != null) {
            hookEngine.resetForNewSession();
        }
    }

    public int contextWindow() {
        return contextWindow;
    }

    public void setContextWindow(int contextWindow) {
        this.contextWindow = contextWindow;
    }

    public long usageAnchor() {
        anchorLock.lock();
        try {
            return usageAnchor;
        } finally {
            anchorLock.unlock();
        }
    }

    public int anchorMessageCount() {
        anchorLock.lock();
        try {
            return anchorMessageCount;
        } finally {
            anchorLock.unlock();
        }
    }

    public void updateAnchor(long usageAnchor, int anchorMessageCount) {
        anchorLock.lock();
        try {
            this.usageAnchor = usageAnchor;
            this.anchorMessageCount = anchorMessageCount;
        } finally {
            anchorLock.unlock();
        }
    }

    public void resetAnchor() {
        updateAnchor(0, 0);
    }

    public long incrementTurnCount() {
        anchorLock.lock();
        try {
            return ++turnCount;
        } finally {
            anchorLock.unlock();
        }
    }

    public void setHookEngine(HookEngine hookEngine) {
        this.hookEngine = hookEngine;
    }

    public void appendReminders(List<String> reminders) {
        if (reminders == null || reminders.isEmpty()) {
            return;
        }
        reminderLock.lock();
        try {
            reminders.stream()
                    .filter(reminder -> reminder != null && !reminder.isBlank())
                    .forEach(pendingReminders::add);
        } finally {
            reminderLock.unlock();
        }
    }

    public List<String> takeReminders() {
        reminderLock.lock();
        try {
            List<String> reminders = List.copyOf(pendingReminders);
            pendingReminders.clear();
            return reminders;
        } finally {
            reminderLock.unlock();
        }
    }
}
