package com.mewcode.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.compact.state.SessionContext;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/** 扫描并构建可恢复会话的摘要列表。 */
public final class SessionList {
    private static final ObjectMapper JSON = new ObjectMapper();

    private SessionList() {
    }

    public static List<SessionInfo> list(Path sessionsDirectory) throws IOException {
        if (!Files.isDirectory(sessionsDirectory)) {
            return List.of();
        }
        List<SessionInfo> sessions = new ArrayList<>();
        try (Stream<Path> directories = Files.list(sessionsDirectory)) {
            for (Path directory : directories.filter(Files::isDirectory).toList()) {
                toSessionInfo(directory).ifPresent(sessions::add);
            }
        }
        sessions.sort(Comparator.comparing(SessionInfo::modifiedAt).reversed());
        return List.copyOf(sessions);
    }

    private static java.util.Optional<SessionInfo> toSessionInfo(Path directory) {
        try {
            String id = directory.getFileName().toString();
            SessionContext.parseSessionTime(id);
            Path archive = directory.resolve("conversation.jsonl");
            if (!Files.isRegularFile(archive)) {
                return java.util.Optional.empty();
            }

            String title = "（无用户消息）";
            String model = "";
            try (Stream<String> lines = Files.lines(archive)) {
                for (String line : lines.toList()) {
                    try {
                        Entry entry = JSON.readValue(line, Entry.class);
                        if (model.isBlank() && entry.model() != null) {
                            model = entry.model();
                        }
                        if ("user".equals(entry.role())) {
                            title = truncate(entry.content());
                            break;
                        }
                    } catch (IOException ignored) {
                        // 单条坏行不能让整个会话消失。
                    }
                }
            }
            return java.util.Optional.of(new SessionInfo(
                    id,
                    title,
                    Files.getLastModifiedTime(archive).toInstant(),
                    model,
                    Files.size(archive),
                    directory));
        } catch (Exception ignored) {
            return java.util.Optional.empty();
        }
    }

    private static String truncate(String content) {
        String normalized = content == null || content.isBlank() ? "（空消息）" : content.strip();
        return normalized.length() <= 50 ? normalized : normalized.substring(0, 49) + "…";
    }
}
