package com.mewcode.team.filelock;

import java.io.IOException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ThreadLocalRandom;

/** 基于 CREATE_NEW 的跨进程短生命周期文件锁。 */
public final class FileLock {
    private static final int MAX_RETRIES = 10;
    private static final Duration STALE_AFTER = Duration.ofSeconds(10);
    private static final long BACKOFF_MIN_MILLIS = 5;
    private static final long BACKOFF_MAX_MILLIS = 100;

    private FileLock() {
    }

    public static Handle acquire(Path lockPath) throws IOException {
        Path normalized = lockPath.toAbsolutePath().normalize();
        Path parent = normalized.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        IOException lastFailure = null;
        for (int attempt = 0; attempt < MAX_RETRIES; attempt++) {
            try {
                Files.newOutputStream(normalized, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE).close();
                return new Handle(normalized);
            } catch (FileAlreadyExistsException exception) {
                lastFailure = exception;
                clearStaleLock(normalized);
                pauseBeforeRetry();
            }
        }
        throw new IOException("无法获取文件锁：" + normalized, lastFailure);
    }

    private static void clearStaleLock(Path lockPath) throws IOException {
        try {
            Instant modifiedAt = Files.getLastModifiedTime(lockPath).toInstant();
            if (modifiedAt.plus(STALE_AFTER).isBefore(Instant.now())) {
                Files.deleteIfExists(lockPath);
            }
        } catch (java.nio.file.NoSuchFileException | java.nio.file.AccessDeniedException ignored) {
            // 其他持有者刚释放锁，下一轮会重新尝试。
        }
    }

    private static void pauseBeforeRetry() throws IOException {
        try {
            Thread.sleep(ThreadLocalRandom.current().nextLong(BACKOFF_MIN_MILLIS, BACKOFF_MAX_MILLIS + 1));
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IOException("等待文件锁时被中断", exception);
        }
    }

    public static final class Handle implements AutoCloseable {
        private final Path path;
        private boolean closed;

        private Handle(Path path) {
            this.path = path;
        }

        @Override
        public void close() throws IOException {
            if (!closed) {
                closed = true;
                Files.deleteIfExists(path);
            }
        }
    }
}
