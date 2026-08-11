package com.mewcode.instructions;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.logging.Logger;

/**
 * 加载项目级、配置级和用户级 MEWCODE.md，并展开受限的 include 指令。
 */
public final class Loader {
    private static final Logger LOG = Logger.getLogger(Loader.class.getName());
    private static final Pattern INCLUDE = Pattern.compile("^@include (.+)$");
    private static final int MAX_DEPTH = 5;

    private final Path projectRoot;
    private final Path userHome;

    public Loader(Path projectRoot) {
        this(projectRoot, Path.of(System.getProperty("user.home")));
    }

    public Loader(Path projectRoot, Path userHome) {
        this.projectRoot = projectRoot.toAbsolutePath().normalize();
        this.userHome = userHome.toAbsolutePath().normalize();
    }

    public String load() {
        List<String> layers = new ArrayList<>();
        addLayer(layers, projectRoot.resolve("MEWCODE.md"), projectRoot);
        addLayer(layers, projectRoot.resolve(".mewcode").resolve("MEWCODE.md"), projectRoot);
        Path userBoundary = userHome.resolve(".mewcode");
        addLayer(layers, userBoundary.resolve("MEWCODE.md"), userBoundary);
        return String.join("\n\n", layers);
    }

    private void addLayer(List<String> layers, Path file, Path boundary) {
        try {
            String content = loadFile(file, boundary, 1, new HashSet<>());
            if (!content.isBlank()) {
                layers.add(content);
            }
        } catch (IOException exception) {
            LOG.warning("无法加载指令文件，已跳过：" + file + "，原因：" + safeMessage(exception));
        }
    }

    String loadFile(Path file, Path boundary, int depth, Set<Path> visited) throws IOException {
        if (!Files.isRegularFile(file)) {
            return "";
        }
        if (depth > MAX_DEPTH) {
            return warning("超过最大嵌套深度", file);
        }

        Path realBoundary = boundary.toRealPath();
        Path realFile = file.toRealPath();
        if (!realFile.startsWith(realBoundary)) {
            return warning("路径超出允许范围", file);
        }
        if (!visited.add(realFile)) {
            return warning("检测到环路", file);
        }

        try {
            byte[] bytes = Files.readAllBytes(realFile);
            if (containsNullByte(bytes)) {
                return warning("二进制文件不可读取", file);
            }
            return expandIncludes(
                    new String(bytes, StandardCharsets.UTF_8),
                    realFile,
                    realBoundary,
                    depth,
                    visited);
        } finally {
            visited.remove(realFile);
        }
    }

    private String expandIncludes(
            String content,
            Path file,
            Path boundary,
            int depth,
            Set<Path> visited) throws IOException {
        List<String> output = new ArrayList<>();
        for (String line : content.split("\\R", -1)) {
            Matcher matcher = INCLUDE.matcher(line);
            if (!matcher.matches()) {
                output.add(line);
                continue;
            }

            Path included = file.getParent().resolve(matcher.group(1)).normalize();
            if (depth >= MAX_DEPTH) {
                output.add(line);
                output.add(warning("超过最大嵌套深度", included));
                continue;
            }
            if (!included.startsWith(boundary)) {
                output.add(warning("路径超出允许范围", included));
                continue;
            }
            if (!Files.isRegularFile(included)) {
                continue;
            }

            Path realIncluded = included.toRealPath();
            if (!realIncluded.startsWith(boundary)) {
                output.add(warning("路径超出允许范围", included));
            } else if (visited.contains(realIncluded)) {
                output.add(warning("检测到环路", included));
            } else {
                output.add(loadFile(realIncluded, boundary, depth + 1, visited));
            }
        }
        return String.join("\n", output);
    }

    private static boolean containsNullByte(byte[] bytes) {
        int limit = Math.min(bytes.length, 512);
        for (int index = 0; index < limit; index++) {
            if (bytes[index] == 0) {
                return true;
            }
        }
        return false;
    }

    private static String warning(String reason, Path path) {
        return "<!-- @include %s，已跳过: %s -->".formatted(reason, path);
    }

    private static String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? "未知错误" : message;
    }
}
