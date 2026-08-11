package com.mewcode.compact;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.locks.ReentrantLock;

/** 会话内最近读取文件的线程安全追踪状态。 */
public final class RecoveryState {
    private final ReentrantLock lock = new ReentrantLock();
    private final Map<String, FileReadRecord> files = new HashMap<>();

    public void recordFile(String path, String content) {
        String normalized = Path.of(path).toAbsolutePath().normalize().toString();
        lock.lock();
        try {
            files.put(normalized, new FileReadRecord(normalized, content, Instant.now()));
        } finally {
            lock.unlock();
        }
    }

    public List<FileReadRecord> snapshot() {
        lock.lock();
        try {
            List<FileReadRecord> records = new ArrayList<>(files.values());
            records.sort(Comparator.comparing(FileReadRecord::timestamp).reversed());
            return List.copyOf(records);
        } finally {
            lock.unlock();
        }
    }

    public void clear() {
        lock.lock();
        try {
            files.clear();
        } finally {
            lock.unlock();
        }
    }
}
