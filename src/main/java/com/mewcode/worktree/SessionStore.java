package com.mewcode.worktree;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;

/** Worktree 会话文件的原子读写。 */
final class SessionStore {
    private static final ObjectMapper JSON = new ObjectMapper();

    private SessionStore() {
    }

    static Optional<WorktreeSession> load(Path path) throws IOException {
        if (!Files.exists(path)) {
            return Optional.empty();
        }
        String content = Files.readString(path, StandardCharsets.UTF_8).strip();
        if (content.isEmpty() || "null".equals(content)) {
            return Optional.empty();
        }
        try {
            return Optional.ofNullable(JSON.readValue(content, WorktreeSession.class));
        } catch (Exception exception) {
            throw new IOException("无法解析 Worktree session", exception);
        }
    }

    static void save(Path path, WorktreeSession session) throws IOException {
        Files.createDirectories(path.toAbsolutePath().normalize().getParent());
        Path temp = path.resolveSibling(path.getFileName() + ".tmp");
        String content = session == null ? "null" : JSON.writeValueAsString(session);
        Files.writeString(temp, content, StandardCharsets.UTF_8);
        try {
            Files.move(temp, path, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(temp, path, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    static void clear(Path path) throws IOException {
        save(path, null);
    }
}
