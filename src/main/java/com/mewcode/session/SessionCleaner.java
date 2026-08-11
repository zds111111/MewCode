package com.mewcode.session;

import com.mewcode.compact.state.SessionContext;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.Comparator;
import java.util.logging.Logger;
import java.util.stream.Stream;

/** 删除超出保留期的新格式会话目录。 */
public final class SessionCleaner {
    private static final Logger LOG = Logger.getLogger(SessionCleaner.class.getName());

    private SessionCleaner() {
    }

    public static void cleanExpired(Path sessionsDirectory, Duration maxAge) {
        if (!Files.isDirectory(sessionsDirectory)) {
            return;
        }
        try (Stream<Path> directories = Files.list(sessionsDirectory)) {
            directories.filter(Files::isDirectory).forEach(directory -> deleteIfExpired(directory, maxAge));
        } catch (IOException exception) {
            LOG.warning("扫描过期会话失败：" + safeMessage(exception));
        }
    }

    private static void deleteIfExpired(Path directory, Duration maxAge) {
        try {
            Instant createdAt = SessionContext.parseSessionTime(directory.getFileName().toString())
                    .atZone(ZoneId.systemDefault())
                    .toInstant();
            if (Duration.between(createdAt, Instant.now()).compareTo(maxAge) <= 0) {
                return;
            }
            try (Stream<Path> contents = Files.walk(directory)) {
                for (Path path : contents.sorted(Comparator.reverseOrder()).toList()) {
                    Files.deleteIfExists(path);
                }
            }
        } catch (Exception exception) {
            // 旧格式或单个删除失败都不影响其他会话。
            if (exception instanceof IOException) {
                LOG.warning("清理过期会话失败：" + directory + "，原因：" + safeMessage((Exception) exception));
            }
        }
    }

    private static String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? "未知错误" : message;
    }
}
