package com.mewcode.team.mailbox;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.team.Persistence;
import com.mewcode.team.filelock.FileLock;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/** 以每个 Agent 一个 JSON 文件实现的 Team 邮箱。 */
public final class Mailbox {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<List<Message>> MESSAGE_LIST = new TypeReference<>() {
    };

    private final Path directory;

    public Mailbox(Path directory) throws IOException {
        this.directory = directory.toAbsolutePath().normalize();
        Files.createDirectories(this.directory);
    }

    public void write(String agentId, Message message) throws IOException {
        try (FileLock.Handle ignored = FileLock.acquire(lockPath(agentId))) {
            List<Message> messages = new ArrayList<>(readUnlocked(agentId));
            long timestamp = message.timestamp() == 0 ? System.currentTimeMillis() : message.timestamp();
            messages.add(message.withTimestamp(timestamp));
            Persistence.atomicWriteJson(mailboxPath(agentId), messages);
        }
    }

    public List<Message> read(String agentId) throws IOException {
        return List.copyOf(readUnlocked(agentId));
    }

    public ReadUnreadResult readUnread(String agentId) throws IOException {
        List<Message> all = readUnlocked(agentId);
        List<Integer> indices = new ArrayList<>();
        List<Message> messages = new ArrayList<>();
        for (int index = 0; index < all.size(); index++) {
            Message message = all.get(index);
            if (!message.read()) {
                indices.add(index);
                messages.add(message);
            }
        }
        return new ReadUnreadResult(indices, messages);
    }

    public void markRead(String agentId, List<Integer> indices) throws IOException {
        if (indices == null || indices.isEmpty()) {
            return;
        }
        try (FileLock.Handle ignored = FileLock.acquire(lockPath(agentId))) {
            List<Message> all = new ArrayList<>(readUnlocked(agentId));
            for (Integer index : indices) {
                if (index != null && index >= 0 && index < all.size()) {
                    all.set(index, all.get(index).withRead(true));
                }
            }
            Persistence.atomicWriteJson(mailboxPath(agentId), all);
        }
    }

    private List<Message> readUnlocked(String agentId) throws IOException {
        Path path = mailboxPath(agentId);
        if (!Files.isRegularFile(path)) {
            return List.of();
        }
        return List.copyOf(JSON.readValue(Files.readAllBytes(path), MESSAGE_LIST));
    }

    private Path mailboxPath(String agentId) {
        return directory.resolve(requireAgentId(agentId) + ".json");
    }

    private Path lockPath(String agentId) {
        return directory.resolve(requireAgentId(agentId) + ".lock");
    }

    private static String requireAgentId(String agentId) {
        if (agentId == null || agentId.isBlank()) {
            throw new IllegalArgumentException("agentId 不能为空");
        }
        if (agentId.contains("/") || agentId.contains("\\") || agentId.contains("..")) {
            throw new IllegalArgumentException("agentId 含非法路径字符");
        }
        return agentId;
    }
}
