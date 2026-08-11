package com.mewcode.llm;

import java.util.Map;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 一次请求或一轮 Agent 执行共享的协作式取消信号。
 */
public final class CancellationToken {
    private final AtomicBoolean cancelled = new AtomicBoolean();
    private final AtomicLong nextListenerId = new AtomicLong();
    private final Map<Long, Runnable> listeners = new ConcurrentHashMap<>();
    private volatile Registration parentRegistration;

    public static CancellationToken childOf(CancellationToken parent) {
        CancellationToken child = new CancellationToken();
        if (parent == null) {
            return child;
        }
        child.parentRegistration = parent.onCancel(child::cancel);
        if (parent.isCancelled()) {
            child.cancel();
        }
        return child;
    }

    public boolean isCancelled() {
        return cancelled.get();
    }

    public boolean cancel() {
        if (!cancelled.compareAndSet(false, true)) {
            return false;
        }
        Registration registration = parentRegistration;
        if (registration != null) {
            registration.close();
            parentRegistration = null;
        }
        listeners.forEach((ignored, listener) -> runSafely(listener));
        listeners.clear();
        return true;
    }

    public Registration onCancel(Runnable listener) {
        Objects.requireNonNull(listener, "listener");
        if (isCancelled()) {
            runSafely(listener);
            return () -> {
            };
        }

        long listenerId = nextListenerId.incrementAndGet();
        listeners.put(listenerId, listener);
        if (isCancelled() && listeners.remove(listenerId) != null) {
            runSafely(listener);
        }
        return () -> listeners.remove(listenerId);
    }

    private static void runSafely(Runnable listener) {
        try {
            listener.run();
        } catch (RuntimeException ignored) {
            // 取消回调失败不能阻止其它资源释放。
        }
    }

    @FunctionalInterface
    public interface Registration extends AutoCloseable {
        @Override
        void close();
    }
}
