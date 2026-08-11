package com.mewcode.compact.state;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Supplier;

/** 会话级工具结果替换账本，确保同一结果的决策在会话内冻结。 */
public final class ContentReplacementState {
    private final ReentrantLock lock = new ReentrantLock();
    private final Set<String> seenIds = new HashSet<>();
    private final Map<String, String> replacements = new HashMap<>();

    public enum Decision {
        KEPT,
        REPLACED,
        SKIP
    }

    public record DecisionResult(Decision decision, String preview) {
        public DecisionResult {
            if (decision == Decision.REPLACED && preview == null) {
                throw new IllegalArgumentException("替换决策必须提供预览内容");
            }
        }
    }

    /**
     * 在同一临界区内完成“查询账本、决定、写入账本”。
     *
     * <p>SKIP 表示本次无法完成落盘，不写入账本，下一轮可重新评估。</p>
     */
    public String decideOnce(
            String id,
            String originalContent,
            Supplier<DecisionResult> decisionSupplier) {
        lock.lock();
        try {
            if (seenIds.contains(id)) {
                return replacements.getOrDefault(id, originalContent);
            }
            DecisionResult result = decisionSupplier.get();
            return switch (result.decision()) {
                case KEPT -> {
                    seenIds.add(id);
                    yield originalContent;
                }
                case REPLACED -> {
                    seenIds.add(id);
                    replacements.put(id, result.preview());
                    yield result.preview();
                }
                case SKIP -> originalContent;
            };
        } finally {
            lock.unlock();
        }
    }

    public void clear() {
        lock.lock();
        try {
            seenIds.clear();
            replacements.clear();
        } finally {
            lock.unlock();
        }
    }
}
