package com.mewcode.skill;

import org.yaml.snakeyaml.Yaml;

import java.io.BufferedReader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * 管理本地 Skill 的发现、元数据和按需正文重读。
 */
public final class SkillCatalog {
    public record SkillMeta(
            String name,
            String description,
            String whenToUse,
            List<String> tags,
            String mode,
            String model,
            String forkContext) {
        public SkillMeta {
            name = requireName(name);
            description = Objects.requireNonNullElse(description, "").strip();
            whenToUse = Objects.requireNonNullElse(whenToUse, "").strip();
            tags = List.copyOf(tags == null ? List.of() : tags);
            mode = normalizeMode(mode);
            model = Objects.requireNonNullElse(model, "").strip();
            forkContext = normalizeForkContext(forkContext);
        }

        private static String requireName(String value) {
            String normalized = value == null ? "" : value.strip();
            if (normalized.isEmpty()) {
                throw new IllegalArgumentException("Skill 名称不能为空");
            }
            return normalized;
        }

        private static String normalizeMode(String value) {
            return "fork".equalsIgnoreCase(value == null ? "" : value.strip()) ? "fork" : "inline";
        }

        private static String normalizeForkContext(String value) {
            String normalized = value == null ? "" : value.strip().toLowerCase(Locale.ROOT);
            return switch (normalized) {
                case "recent", "full" -> normalized;
                default -> "none";
            };
        }
    }

    public record Skill(SkillMeta meta, String promptBody, Path sourceDir, boolean bodyLoaded) {
        public Skill {
            meta = Objects.requireNonNull(meta, "meta");
            promptBody = Objects.requireNonNullElse(promptBody, "");
            sourceDir = sourceDir == null ? null : sourceDir.toAbsolutePath().normalize();
        }

        public Skill withBody(String body) {
            return new Skill(meta, body, sourceDir, true);
        }
    }

    private final LinkedHashMap<String, Skill> skills = new LinkedHashMap<>();
    private final LinkedHashMap<String, Path> sources = new LinkedHashMap<>();

    public synchronized void register(Skill skill) {
        Objects.requireNonNull(skill, "skill");
        String name = skill.meta().name();
        skills.remove(name);
        sources.remove(name);
        skills.put(name, skill);
        if (skill.sourceDir() != null) {
            sources.put(name, skill.sourceDir());
        }
    }

    public synchronized Optional<Skill> get(String name) {
        return Optional.ofNullable(skills.get(normalizeLookupName(name)));
    }

    public synchronized Optional<Skill> getFull(String name) {
        String normalized = normalizeLookupName(name);
        Skill cached = skills.get(normalized);
        if (cached == null || cached.sourceDir() == null) {
            return Optional.ofNullable(cached);
        }
        try {
            Skill refreshed = loadSkill(cached.sourceDir());
            if (refreshed != null) {
                register(refreshed);
                return Optional.of(refreshed);
            }
        } catch (IOException ignored) {
            // 编辑期间的短暂读取失败不应让已加载的 Skill 不可用。
        }
        return Optional.of(cached);
    }

    public synchronized List<SkillMeta> list() {
        return skills.values().stream().map(Skill::meta).toList();
    }

    /** 返回供自动匹配使用的当前元数据快照，不包含 Skill 正文或来源路径。 */
    public synchronized List<SkillMeta> matchingCandidates() {
        return list();
    }

    public synchronized Optional<Path> source(String name) {
        return Optional.ofNullable(sources.get(normalizeLookupName(name)));
    }

    public synchronized void reload(Path workDir) {
        loadCatalog(workDir);
    }

    public synchronized void loadCatalog(Path workDir) {
        skills.clear();
        sources.clear();
        loadTier(Path.of(System.getProperty("user.home")).resolve(".mewcode").resolve("skills"));
        if (workDir != null) {
            loadTier(workDir.toAbsolutePath().normalize().resolve(".mewcode").resolve("skills"));
        }
    }

    public synchronized void loadFromDirectory(Path directory) {
        loadTier(directory);
    }

    public synchronized String buildActiveContext(Set<String> activeSkillNames) {
        if (activeSkillNames == null || activeSkillNames.isEmpty()) {
            return "";
        }
        StringBuilder context = new StringBuilder("## Active Skills\n");
        for (String name : activeSkillNames) {
            Skill skill = skills.get(normalizeLookupName(name));
            if (skill == null) {
                continue;
            }
            Skill full = getFull(skill.meta().name()).orElse(skill);
            context.append("\n### ").append(full.meta().name()).append("\n\n")
                    .append(full.promptBody()).append('\n');
        }
        return context.toString().equals("## Active Skills\n") ? "" : context.toString();
    }

    private void loadTier(Path tierDirectory) {
        if (tierDirectory == null || !Files.isDirectory(tierDirectory)) {
            return;
        }
        try (var entries = Files.list(tierDirectory)) {
            entries.filter(Files::isDirectory)
                    .sorted()
                    .forEach(directory -> {
                        try {
                            Skill skill = loadSkill(directory);
                            if (skill != null) {
                                register(skill);
                            }
                        } catch (IOException ignored) {
                            // 单个 Skill 的损坏不应阻断同层其他 Skill。
                        }
                    });
        } catch (IOException ignored) {
            // 无法读取整个层级时按空目录处理。
        }
    }

    private Skill loadSkill(Path directory) throws IOException {
        Path yaml = directory.resolve("skill.yaml");
        Path prompt = directory.resolve("prompt.md");
        if (Files.isRegularFile(yaml) && Files.isRegularFile(prompt)) {
            return loadFromYamlAndPrompt(directory, yaml, prompt);
        }
        Path skillMarkdown = directory.resolve("SKILL.md");
        return Files.isRegularFile(skillMarkdown) ? parseSkillMD(directory, skillMarkdown) : null;
    }

    private Skill loadFromYamlAndPrompt(Path directory, Path yamlFile, Path promptFile) throws IOException {
        Map<String, Object> metadata = yamlMap(Files.readString(yamlFile, StandardCharsets.UTF_8));
        String body = Files.readString(promptFile, StandardCharsets.UTF_8);
        return new Skill(metaFromMap(metadata, directory, descriptionFromBody(body)), body, directory, true);
    }

    private Skill parseSkillMD(Path directory, Path skillFile) throws IOException {
        String content = Files.readString(skillFile, StandardCharsets.UTF_8);
        MarkdownParts parts = splitMarkdown(content);
        Map<String, Object> metadata;
        try {
            metadata = parts.frontMatter().isBlank() ? Map.of() : yamlMap(parts.frontMatter());
        } catch (RuntimeException ignored) {
            metadata = Map.of();
            parts = new MarkdownParts("", content);
        }
        return new Skill(metaFromMap(metadata, directory, descriptionFromBody(parts.body())),
                parts.body(), directory, true);
    }

    private static MarkdownParts splitMarkdown(String content) {
        if (content == null || !content.startsWith("---")) {
            return new MarkdownParts("", Objects.requireNonNullElse(content, ""));
        }
        int firstLineEnd = content.indexOf('\n');
        if (firstLineEnd < 0 || !content.substring(0, firstLineEnd).strip().equals("---")) {
            return new MarkdownParts("", content);
        }
        int cursor = firstLineEnd + 1;
        while (cursor <= content.length()) {
            int lineEnd = content.indexOf('\n', cursor);
            int effectiveEnd = lineEnd < 0 ? content.length() : lineEnd;
            if (content.substring(cursor, effectiveEnd).strip().equals("---")) {
                String frontMatter = content.substring(firstLineEnd + 1, cursor);
                String body = lineEnd < 0 ? "" : content.substring(lineEnd + 1);
                return new MarkdownParts(frontMatter, body);
            }
            if (lineEnd < 0) {
                break;
            }
            cursor = lineEnd + 1;
        }
        return new MarkdownParts("", content);
    }

    private static Map<String, Object> yamlMap(String yaml) {
        Object loaded = new Yaml().load(yaml);
        if (!(loaded instanceof Map<?, ?> raw)) {
            return Map.of();
        }
        LinkedHashMap<String, Object> map = new LinkedHashMap<>();
        raw.forEach((key, value) -> {
            if (key != null) {
                map.put(key.toString(), value);
            }
        });
        return map;
    }

    private static SkillMeta metaFromMap(Map<String, Object> metadata, Path directory, String fallbackDescription) {
        String name = stringValue(metadata, "name");
        if (name.isBlank()) {
            name = defaultName(directory);
        }
        String description = stringValue(metadata, "description");
        if (description.isBlank()) {
            description = fallbackDescription;
        }
        String mode = stringValue(metadata, "mode");
        if (mode.isBlank() && "fork".equalsIgnoreCase(stringValue(metadata, "context"))) {
            mode = "fork";
        }
        return new SkillMeta(
                name,
                description,
                firstNonBlank(stringValue(metadata, "when_to_use"), stringValue(metadata, "whenToUse")),
                stringList(metadata.get("tags")),
                mode,
                stringValue(metadata, "model"),
                firstNonBlank(stringValue(metadata, "fork_context"), stringValue(metadata, "forkContext")));
    }

    private static String defaultName(Path directory) {
        Path fileName = directory == null ? null : directory.getFileName();
        String raw = fileName == null ? "skill" : fileName.toString();
        String normalized = raw.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", "-");
        return normalized.isBlank() ? "skill" : normalized;
    }

    private static String descriptionFromBody(String body) {
        try (BufferedReader reader = new BufferedReader(new java.io.StringReader(Objects.requireNonNullElse(body, "")))) {
            String line;
            while ((line = reader.readLine()) != null) {
                String candidate = line.strip();
                if (!candidate.isEmpty() && !candidate.startsWith("#")) {
                    return candidate;
                }
            }
        } catch (IOException ignored) {
            // StringReader 不会抛出 I/O 异常，保留空描述作为兜底。
        }
        return "";
    }

    private static String normalizeLookupName(String name) {
        return name == null ? "" : name.strip();
    }

    private static String stringValue(Map<String, Object> values, String key) {
        Object value = values.get(key);
        return value == null ? "" : value.toString().strip();
    }

    private static String firstNonBlank(String first, String second) {
        return first == null || first.isBlank() ? Objects.requireNonNullElse(second, "") : first;
    }

    private static List<String> stringList(Object value) {
        if (value instanceof Collection<?> collection) {
            List<String> items = new ArrayList<>();
            for (Object item : collection) {
                if (item != null && !item.toString().isBlank()) {
                    items.add(item.toString().strip());
                }
            }
            return items;
        }
        if (value == null || value.toString().isBlank()) {
            return List.of();
        }
        return List.of(value.toString().strip());
    }

    private record MarkdownParts(String frontMatter, String body) {
    }
}
