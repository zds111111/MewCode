package com.mewcode.memory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;

/** 管理单个层级的笔记 Markdown 文件与 MEMORY.md 索引。 */
public final class Store {
    private static final String INDEX_FILE = "MEMORY.md";

    private final Path directory;
    private final ReentrantLock lock = new ReentrantLock();

    public Store(Path directory) {
        this.directory = directory.toAbsolutePath().normalize();
    }

    public String loadIndex() throws IOException {
        Path index = directory.resolve(INDEX_FILE);
        return Files.isRegularFile(index) ? Files.readString(index, StandardCharsets.UTF_8) : "";
    }

    public void ensureDirectory() throws IOException {
        Files.createDirectories(directory);
    }

    public void apply(List<UpdateAction> actions) throws IOException {
        lock.lock();
        try {
            ensureDirectory();
            for (UpdateAction action : actions) {
                applyOne(action);
            }
        } finally {
            lock.unlock();
        }
    }

    StoreListing listNotes() throws IOException {
        lock.lock();
        try {
            if (!Files.isDirectory(directory)) {
                return new StoreListing(List.of(), List.of());
            }
            List<Path> files;
            try (Stream<Path> paths = Files.list(directory)) {
                files = paths
                        .filter(Files::isRegularFile)
                        .filter(path -> path.getFileName().toString().endsWith(".md"))
                        .filter(path -> !INDEX_FILE.equals(path.getFileName().toString()))
                        .sorted()
                        .toList();
            }
            List<Note> notes = new ArrayList<>();
            boolean skippedUnreadableNote = false;
            for (Path file : files) {
                try {
                    notes.add(readNote(file));
                } catch (Exception ignored) {
                    skippedUnreadableNote = true;
                }
            }
            List<String> warnings = skippedUnreadableNote
                    ? List.of("部分记忆无法读取，已跳过。")
                    : List.of();
            return new StoreListing(notes, warnings);
        } finally {
            lock.unlock();
        }
    }

    List<String> listFileNames() throws IOException {
        lock.lock();
        try {
            if (!Files.isDirectory(directory)) {
                return List.of();
            }
            try (Stream<Path> paths = Files.list(directory)) {
                return paths
                        .filter(Files::isRegularFile)
                        .map(path -> path.getFileName().toString())
                        .filter(name -> name.endsWith(".md"))
                        .filter(name -> !INDEX_FILE.equals(name))
                        .sorted()
                        .toList();
            }
        } finally {
            lock.unlock();
        }
    }

    boolean deleteNote(String filename) throws IOException {
        lock.lock();
        try {
            Path file = safeFile(requireFilename(filename));
            if (!Files.isRegularFile(file)) {
                return false;
            }
            Note old = readNote(file);
            Files.delete(file);
            replaceIndexLine(old, null);
            return true;
        } finally {
            lock.unlock();
        }
    }

    private void applyOne(UpdateAction action) throws IOException {
        if (action == null || action.action() == null) {
            return;
        }
        switch (action.action()) {
            case "create" -> create(action);
            case "update" -> update(action);
            case "delete" -> delete(action);
            default -> throw new IOException("未知记忆操作：" + action.action());
        }
    }

    private void create(UpdateAction action) throws IOException {
        NoteType type = NoteType.fromWire(require(action.type(), "create.type"));
        String slug = requireSlug(action.slug());
        String filename = type.wire() + "_" + slug + ".md";
        Instant now = Instant.now();
        Note note = new Note(
                type,
                require(action.title(), "create.title"),
                slug,
                require(action.content(), "create.content"),
                filename,
                now,
                now);
        writeNote(note);
        replaceIndexLine(null, note);
    }

    private void update(UpdateAction action) throws IOException {
        Path file = safeFile(requireFilename(action.filename()));
        if (!Files.isRegularFile(file)) {
            return;
        }
        Note old = readNote(file);
        Note note = new Note(
                old.type(),
                action.title() == null || action.title().isBlank() ? old.title() : action.title().strip(),
                old.slug(),
                require(action.content(), "update.content"),
                old.filename(),
                old.created(),
                Instant.now());
        writeNote(note);
        replaceIndexLine(old, note);
    }

    private void delete(UpdateAction action) throws IOException {
        Path file = safeFile(requireFilename(action.filename()));
        Note old = Files.isRegularFile(file) ? readNote(file) : null;
        Files.deleteIfExists(file);
        replaceIndexLine(old, null);
    }

    private void writeNote(Note note) throws IOException {
        Files.writeString(safeFile(note.filename()), """
                ---
                type: %s
                title: %s
                created: %s
                updated: %s
                ---
                %s
                """.formatted(
                        note.type().wire(),
                        note.title(),
                        note.created(),
                        note.updated(),
                        note.content().strip()),
                StandardCharsets.UTF_8);
    }

    private void replaceIndexLine(Note old, Note replacement) throws IOException {
        Path index = directory.resolve(INDEX_FILE);
        List<String> lines = Files.isRegularFile(index)
                ? new ArrayList<>(Files.readAllLines(index, StandardCharsets.UTF_8))
                : new ArrayList<>();
        if (old != null) {
            String prefix = "- [%s] %s —".formatted(old.type().wire(), old.title());
            lines.removeIf(line -> line.startsWith(prefix));
        }
        if (replacement != null) {
            lines.add(indexLine(replacement));
        }
        String content = lines.isEmpty() ? "" : String.join("\n", lines) + "\n";
        Files.writeString(index, content, StandardCharsets.UTF_8);
    }

    private static String indexLine(Note note) {
        String summary = note.content().replaceAll("\\s+", " ").strip();
        if (summary.length() > 120) {
            summary = summary.substring(0, 119) + "…";
        }
        return "- [%s] %s — %s".formatted(note.type().wire(), note.title(), summary);
    }

    private Note readNote(Path file) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        String[] parts = text.split("(?m)^---\\R", 3);
        if (parts.length < 3) {
            throw new IOException("笔记 frontmatter 不完整：" + file);
        }
        String type = null;
        String title = null;
        Instant created = null;
        Instant updated = null;
        for (String line : parts[1].split("\\R")) {
            int separator = line.indexOf(':');
            if (separator < 0) {
                continue;
            }
            String key = line.substring(0, separator).strip();
            String value = line.substring(separator + 1).strip();
            switch (key) {
                case "type" -> type = value;
                case "title" -> title = value;
                case "created" -> created = Instant.parse(value);
                case "updated" -> updated = Instant.parse(value);
                default -> {
                }
            }
        }
        String filename = file.getFileName().toString();
        String prefix = NoteType.fromWire(require(type, "frontmatter.type")).wire() + "_";
        String slug = filename.startsWith(prefix) && filename.endsWith(".md")
                ? filename.substring(prefix.length(), filename.length() - 3)
                : filename.toLowerCase(Locale.ROOT);
        return new Note(
                NoteType.fromWire(type),
                require(title, "frontmatter.title"),
                slug,
                parts[2].strip(),
                filename,
                created == null ? Instant.now() : created,
                updated == null ? Instant.now() : updated);
    }

    private Path safeFile(String filename) throws IOException {
        Path file = directory.resolve(filename).normalize();
        if (!file.startsWith(directory)) {
            throw new IOException("笔记文件路径超出范围：" + filename);
        }
        return file;
    }

    private static String require(String value, String field) throws IOException {
        if (value == null || value.isBlank()) {
            throw new IOException("缺少字段：" + field);
        }
        return value.strip();
    }

    private static String requireFilename(String filename) throws IOException {
        String value = require(filename, "filename");
        if (!value.matches("[a-z][a-z0-9_]*\\.md")) {
            throw new IOException("非法笔记文件名：" + value);
        }
        return value;
    }

    private static String requireSlug(String slug) throws IOException {
        String value = require(slug, "slug");
        if (!value.matches("[a-z][a-z0-9_]*")) {
            throw new IOException("非法笔记 slug：" + value);
        }
        return value;
    }
}

record StoreListing(List<Note> notes, List<String> warnings) {
    StoreListing {
        notes = List.copyOf(notes);
        warnings = List.copyOf(warnings);
    }
}
