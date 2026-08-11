package com.mewcode.todo;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 以 session 目录为边界保存待办，避免不同对话之间共享状态。 */
public final class TodoStore {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<List<TodoItem>> TODO_LIST = new TypeReference<>() {
    };
    private static final Pattern ID_PATTERN = Pattern.compile("todo-(\\d+)");

    private final Path file;

    public TodoStore(Path sessionDirectory) {
        if (sessionDirectory == null) {
            throw new IllegalArgumentException("缺少会话目录");
        }
        file = sessionDirectory.toAbsolutePath().normalize().resolve("todos.json");
    }

    public TodoItem add(String content) throws IOException {
        String normalized = content == null ? "" : content.strip();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("待办内容不能为空");
        }
        List<TodoItem> todos = loadMutable();
        TodoItem item = new TodoItem(nextId(todos), normalized, false, Instant.now().toEpochMilli(), null);
        todos.add(item);
        write(todos);
        return item;
    }

    public List<TodoItem> list() throws IOException {
        return List.copyOf(loadMutable());
    }

    public Optional<TodoItem> complete(String id) throws IOException {
        String normalized = id == null ? "" : id.strip();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("待办 ID 不能为空");
        }
        List<TodoItem> todos = loadMutable();
        for (int index = 0; index < todos.size(); index++) {
            TodoItem item = todos.get(index);
            if (!item.id().equals(normalized)) {
                continue;
            }
            TodoItem completed = item.completed() ? item : item.complete(Instant.now().toEpochMilli());
            todos.set(index, completed);
            write(todos);
            return Optional.of(completed);
        }
        return Optional.empty();
    }

    public Path file() {
        return file;
    }

    private List<TodoItem> loadMutable() throws IOException {
        if (!Files.exists(file)) {
            return new ArrayList<>();
        }
        try {
            List<TodoItem> todos = JSON.readValue(file.toFile(), TODO_LIST);
            if (todos == null) {
                return new ArrayList<>();
            }
            validate(todos);
            return new ArrayList<>(todos);
        } catch (IOException | IllegalArgumentException exception) {
            throw new IOException("读取待办失败：" + file, exception);
        }
    }

    private void write(List<TodoItem> todos) throws IOException {
        Files.createDirectories(file.getParent());
        Path temporary = Files.createTempFile(file.getParent(), "todos-", ".tmp");
        try {
            JSON.writeValue(temporary.toFile(), todos);
            try {
                Files.move(
                        temporary,
                        file,
                        StandardCopyOption.ATOMIC_MOVE,
                        StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private static void validate(List<TodoItem> todos) {
        long distinct = todos.stream().map(TodoItem::id).distinct().count();
        if (distinct != todos.size()) {
            throw new IllegalArgumentException("待办数据包含重复 ID");
        }
    }

    private static String nextId(List<TodoItem> todos) {
        long next = todos.stream()
                .map(TodoItem::id)
                .map(ID_PATTERN::matcher)
                .filter(Matcher::matches)
                .mapToLong(matcher -> Long.parseLong(matcher.group(1)))
                .max()
                .orElse(0) + 1;
        return "todo-%04d".formatted(next);
    }
}
