package com.mewcode.team;

import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/** Team 配置与协作文件共用的 JSON 持久化辅助方法。 */
public final class Persistence {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern UNSAFE_NAME = Pattern.compile("[^a-zA-Z0-9._-]+");

    private Persistence() {
    }

    public static String sanitize(String name) {
        if (name == null || name.isBlank()) {
            return "";
        }
        String sanitized = UNSAFE_NAME.matcher(name.strip()).replaceAll("-");
        return sanitized.replaceAll("^-+|-+$", "");
    }

    public static void atomicWriteJson(Path path, Object value) throws IOException {
        Path target = path.toAbsolutePath().normalize();
        Path parent = target.getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path temporary = target.resolveSibling(target.getFileName() + ".tmp." + UUID.randomUUID());
        try {
            Files.write(temporary, JSON.writerWithDefaultPrettyPrinter().writeValueAsBytes(value));
            try {
                Files.move(
                        temporary,
                        target,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException exception) {
                Files.move(temporary, target, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public static <T> Optional<T> readJson(Path path, Class<T> type) throws IOException {
        if (!Files.isRegularFile(path)) {
            return Optional.empty();
        }
        return Optional.of(JSON.readValue(Files.readAllBytes(path), type));
    }

    static void reloadFromDiskLocked(Team team) throws IOException {
        Optional<Team.Snapshot> snapshot = readJson(team.configPath(), Team.Snapshot.class);
        snapshot.ifPresent(team::replaceMembersFromDiskLocked);
    }
}
