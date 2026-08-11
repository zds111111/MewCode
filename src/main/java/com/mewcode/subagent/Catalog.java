package com.mewcode.subagent;

import com.mewcode.permission.Mode;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 加载并解析 builtin、用户级和项目级子 Agent 定义。 */
public final class Catalog {
    private final Object lock = new Object();
    private final Map<String, Definition> definitions = new HashMap<>();
    private final EnumMap<Source, List<Definition>> bySource = new EnumMap<>(Source.class);

    public static Catalog load(Path root) {
        Catalog catalog = new Catalog();
        catalog.addAll(BuiltinLoader.builtinDefinitions());
        catalog.addAll(loadDirectory(Path.of(System.getProperty("user.home"), ".mewcode", "agents"), Source.USER));
        if (root != null) {
            catalog.addAll(loadDirectory(root.toAbsolutePath().normalize().resolve(".mewcode").resolve("agents"),
                    Source.PROJECT));
        }
        return catalog;
    }

    public Optional<Definition> resolve(String name) {
        synchronized (lock) {
            return Optional.ofNullable(definitions.get(name == null ? "" : name.strip()));
        }
    }

    public List<Definition> list() {
        synchronized (lock) {
            return definitions.values().stream().sorted(Comparator.comparing(Definition::name)).toList();
        }
    }

    public List<Definition> listBySource(Source source) {
        synchronized (lock) {
            return List.copyOf(bySource.getOrDefault(source, List.of()));
        }
    }

    public Definition forkDefinition() {
        return new Definition("__fork__", "Fork based subagent", List.of(), List.of(),
                "inherit", 25, Mode.DEFAULT, false, true, "", "", Source.BUILTIN, "");
    }

    private void addAll(List<Definition> loaded) {
        synchronized (lock) {
            for (Definition definition : loaded) {
                definitions.put(definition.name(), definition);
                bySource.computeIfAbsent(definition.source(), ignored -> new ArrayList<>()).add(definition);
            }
        }
    }

    private static List<Definition> loadDirectory(Path directory, Source source) {
        if (!Files.isDirectory(directory)) {
            return List.of();
        }
        try (var entries = Files.list(directory)) {
            return entries.filter(path -> path.getFileName().toString().endsWith(".md"))
                    .sorted()
                    .map(path -> parseSafely(path, source))
                    .flatMap(Optional::stream)
                    .toList();
        } catch (IOException exception) {
            System.err.println("subagent: 无法读取目录：" + directory + "：" + exception.getMessage());
            return List.of();
        }
    }

    private static Optional<Definition> parseSafely(Path path, Source source) {
        try {
            return Optional.of(Parser.parseFile(path, source));
        } catch (Exception exception) {
            System.err.println("subagent: 忽略无效定义 " + path + "：" + exception.getMessage());
            return Optional.empty();
        }
    }
}
