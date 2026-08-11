package com.mewcode.compact.state;

import com.mewcode.compact.CompactConstants;

import java.util.concurrent.locks.ReentrantLock;

/** 仅用于自动摘要路径的连续失败熔断状态。 */
public final class AutoCompactTrackingState {
    private final ReentrantLock lock = new ReentrantLock();
    private int consecutiveFailures;

    public void recordSuccess() {
        lock.lock();
        try {
            consecutiveFailures = 0;
        } finally {
            lock.unlock();
        }
    }

    public void recordFailure() {
        lock.lock();
        try {
            consecutiveFailures++;
        } finally {
            lock.unlock();
        }
    }

    public boolean tripped() {
        lock.lock();
        try {
            return consecutiveFailures >= CompactConstants.MAX_CONSECUTIVE_AUTO_COMPACT_FAILURES;
        } finally {
            lock.unlock();
        }
    }

    public void clear() {
        lock.lock();
        try {
            consecutiveFailures = 0;
        } finally {
            lock.unlock();
        }
    }
}
