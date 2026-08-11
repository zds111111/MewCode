package com.mewcode.team.filelock;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileLockTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void releasesTheLockWhenTheHandleCloses() throws Exception {
        Path lock = temporaryDirectory.resolve("mailbox.lock");
        try (FileLock.Handle ignored = FileLock.acquire(lock)) {
            assertTrue(Files.exists(lock));
        }
        assertFalse(Files.exists(lock));

        try (FileLock.Handle ignored = FileLock.acquire(lock)) {
            assertTrue(Files.exists(lock));
        }
    }

    @Test
    void replacesAStaleLock() throws Exception {
        Path lock = temporaryDirectory.resolve("stale.lock");
        Files.createFile(lock);
        Files.setLastModifiedTime(lock, FileTime.from(Instant.now().minusSeconds(11)));

        try (FileLock.Handle ignored = FileLock.acquire(lock)) {
            assertTrue(Files.exists(lock));
        }
    }
}
