package com.mewcode.session;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.conversation.Message;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** 从 JSONL 中恢复最近一次压缩后的有效消息。 */
public final class SessionLoader {
    private static final ObjectMapper JSON = new ObjectMapper();

    private SessionLoader() {
    }

    public static LoadedSession loadSession(Path sessionDirectory) throws IOException {
        Path archive = sessionDirectory.resolve("conversation.jsonl");
        List<Message> messages = new ArrayList<>();
        long latestTimestamp = 0;
        try (var lines = Files.lines(archive)) {
            for (String line : lines.toList()) {
                try {
                    Entry entry = JSON.readValue(line, Entry.class);
                    if ("compact".equals(entry.type())) {
                        messages.clear();
                        latestTimestamp = entry.ts();
                        continue;
                    }
                    if (entry.role() == null) {
                        continue;
                    }
                    messages.add(entry.toMessage());
                    latestTimestamp = Math.max(latestTimestamp, entry.ts());
                } catch (Exception ignored) {
                    // 崩溃留下的半行或损坏行直接跳过。
                }
            }
        }
        return new LoadedSession(truncateOrphanedToolCalls(messages), latestTimestamp);
    }

    public static List<Message> load(Path sessionDirectory) throws IOException {
        return loadSession(sessionDirectory).messages();
    }

    public static List<Message> truncateOrphanedToolCalls(List<Message> messages) {
        List<Message> copy = new ArrayList<>(messages);
        if (!copy.isEmpty()) {
            Message last = copy.getLast();
            if (last.role() == Message.Role.ASSISTANT && !last.toolCalls().isEmpty()) {
                copy.removeLast();
            }
        }
        return List.copyOf(copy);
    }

    public record LoadedSession(List<Message> messages, long lastTimestamp) {
        public LoadedSession {
            messages = List.copyOf(messages);
        }
    }
}
