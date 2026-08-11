package com.mewcode.compact.state;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.HexFormat;

/** 当前进程会话的落盘目录与会话标识。 */
public record SessionContext(String sessionId, Path sessionDirectory, Path spillDirectory) {
    private static final DateTimeFormatter ID_TIME_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    public static SessionContext create(Path workspace) throws IOException {
        String sessionId = newSessionId();
        Path sessionDirectory = sessionDirectory(workspace, sessionId);
        Path spillDirectory = sessionDirectory.resolve("tool-results");
        Files.createDirectories(spillDirectory);
        return new SessionContext(sessionId, sessionDirectory, spillDirectory);
    }

    public static SessionContext open(Path workspace, String sessionId) throws IOException {
        Path sessionDirectory = sessionDirectory(workspace, sessionId);
        if (!Files.isDirectory(sessionDirectory)) {
            throw new IOException("会话目录不存在：" + sessionDirectory);
        }
        return new SessionContext(sessionId, sessionDirectory, sessionDirectory.resolve("tool-results"));
    }

    public static LocalDateTime parseSessionTime(String sessionId) {
        if (sessionId == null || !sessionId.matches("\\d{8}-\\d{6}-[0-9a-f]{4}")) {
            throw new DateTimeParseException("不是新的会话 ID 格式", String.valueOf(sessionId), 0);
        }
        return LocalDateTime.parse(sessionId.substring(0, 15), ID_TIME_FORMAT);
    }

    static String newSessionId() {
        byte[] randomBytes = new byte[2];
        new SecureRandom().nextBytes(randomBytes);
        return ID_TIME_FORMAT.format(LocalDateTime.now())
                + "-"
                + HexFormat.of().formatHex(randomBytes);
    }

    private static Path sessionDirectory(Path workspace, String sessionId) {
        return workspace.toAbsolutePath()
                .normalize()
                .resolve(".mewcode")
                .resolve("sessions")
                .resolve(sessionId);
    }
}
