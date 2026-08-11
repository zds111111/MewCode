package com.mewcode.skill;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.Comparator;
import java.util.Base64;
import java.util.UUID;

/**
 * 通过 GitHub Contents API 下载并原子安装 Skill。
 */
public final class SkillInstaller {
    public static final long MAX_FILE_SIZE = 1L * 1024 * 1024;
    public static final long MAX_TOTAL_SIZE = 8L * 1024 * 1024;
    public static final int MAX_FILE_COUNT = 64;
    public static final int MAX_RECURSION_DEPTH = 4;

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final URI GITHUB_API = URI.create("https://api.github.com/");

    private final HttpClient client;
    private final URI apiBase;

    public SkillInstaller() {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(20)).build(), GITHUB_API);
    }

    SkillInstaller(HttpClient client, URI apiBase) {
        this.client = client;
        this.apiBase = apiBase;
    }

    public SkillSource parseSkillURL(String value) {
        URI uri;
        try {
            uri = URI.create(value);
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("无效的 Skill URL");
        }
        String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase();
        String[] segments = java.util.Arrays.stream(uri.getPath().split("/"))
                .filter(segment -> !segment.isBlank())
                .toArray(String[]::new);
        if ("github.com".equals(host) && segments.length >= 5 && "tree".equals(segments[2])) {
            return new SkillSource(segments[0], segments[1], segments[3], joinFrom(segments, 4));
        }
        if ("raw.githubusercontent.com".equals(host) && segments.length >= 4) {
            return new SkillSource(segments[0], segments[1], segments[2], joinFrom(segments, 3));
        }
        if ("skills.sh".equals(host) && segments.length >= 2) {
            return new SkillSource(segments[0], segments[1], "", joinFrom(segments, 2));
        }
        throw new IllegalArgumentException("仅支持 skills.sh、GitHub tree 和 raw.githubusercontent.com URL");
    }

    public InstallReport install(SkillSource source, Path installRoot) throws IOException {
        if (installRoot == null) {
            throw new IllegalArgumentException("安装目录不能为空");
        }
        Path root = installRoot.toAbsolutePath().normalize();
        Files.createDirectories(root);
        String skillName = safeInstallName(source.installName());
        Path staging = root.resolve(".staging-" + UUID.randomUUID());
        Path destination = root.resolve(skillName).normalize();
        requireWithin(root, staging);
        requireWithin(root, destination);
        DownloadStats stats = new DownloadStats();
        try {
            Files.createDirectory(staging);
            JsonNode entry = contents(source, source.path());
            if (entry.isArray()) {
                downloadDirectory(source, entry, source.path(), staging, 0, stats);
            } else if (isFile(entry)) {
                downloadFile(source, entry, staging.resolve(fileName(entry.path("path").asText())), staging, stats);
            } else {
                throw new IOException("远程地址不是可下载的 Skill 目录或文件");
            }
            if (!Files.isRegularFile(staging.resolve("SKILL.md"))) {
                throw new IOException("下载内容不包含 SKILL.md");
            }
            replaceAtomically(staging, destination, root);
            return new InstallReport(skillName, destination, stats.fileCount, stats.totalBytes);
        } catch (IOException | RuntimeException exception) {
            deleteRecursively(staging, root);
            if (exception instanceof IOException ioException) {
                throw ioException;
            }
            throw new IOException(exception.getMessage(), exception);
        }
    }

    private void downloadDirectory(
            SkillSource source,
            JsonNode entries,
            String rootPath,
            Path staging,
            int depth,
            DownloadStats stats) throws IOException {
        if (depth > MAX_RECURSION_DEPTH) {
            throw new IOException("Skill 目录层级超过限制：" + MAX_RECURSION_DEPTH);
        }
        for (JsonNode entry : entries) {
            String type = entry.path("type").asText();
            String remotePath = entry.path("path").asText();
            Path local = staging.resolve(relativePath(rootPath, remotePath)).normalize();
            requireWithin(staging, local);
            if ("file".equals(type)) {
                downloadFile(source, entry, local, staging, stats);
            } else if ("dir".equals(type)) {
                downloadDirectory(source, contents(source, remotePath), rootPath, staging, depth + 1, stats);
            }
        }
    }

    private void downloadFile(
            SkillSource source,
            JsonNode entry,
            Path destination,
            Path staging,
            DownloadStats stats) throws IOException {
        if (stats.fileCount >= MAX_FILE_COUNT) {
            throw new IOException("Skill 文件数量超过限制：" + MAX_FILE_COUNT);
        }
        requireWithin(staging, destination);
        Files.createDirectories(destination.getParent());
        JsonNode file = contents(source, entry.path("path").asText());
        if (!isFile(file)) {
            throw new IOException("GitHub Contents API 未返回文件：" + entry.path("path").asText());
        }
        if (!file.has("content")) {
            throw new IOException("GitHub Contents API 未返回文件内容：" + entry.path("path").asText());
        }
        String encoded = file.path("content").asText();
        byte[] content = new byte[0];
        if (!encoded.isBlank()) {
            try {
                content = Base64.getMimeDecoder().decode(encoded);
            } catch (IllegalArgumentException exception) {
                throw new IOException("GitHub 文件内容不是有效 Base64：" + entry.path("path").asText(), exception);
            }
        } else if (file.path("size").asLong(-1) > 0) {
            throw new IOException("GitHub Contents API 未返回文件内容：" + entry.path("path").asText());
        }
        if (content.length > MAX_FILE_SIZE) {
            throw new IOException("Skill 单个文件超过限制：" + MAX_FILE_SIZE + " bytes");
        }
        if (stats.totalBytes + content.length > MAX_TOTAL_SIZE) {
            throw new IOException("Skill 总大小超过限制：" + MAX_TOTAL_SIZE + " bytes");
        }
        Files.write(destination, content);
        stats.fileCount++;
        stats.totalBytes += content.length;
    }

    private JsonNode contents(SkillSource source, String path) throws IOException {
        URI uri = contentsUri(source, path);
        try {
            HttpResponse<String> response = client.send(request(uri), HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                throw new IOException("GitHub Contents API 请求失败，HTTP " + response.statusCode());
            }
            return JSON.readTree(response.body());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IOException("查询远程 Skill 已取消", exception);
        }
    }

    private URI contentsUri(SkillSource source, String path) {
        String base = apiBase.toString();
        if (!base.endsWith("/")) {
            base += "/";
        }
        String encodedPath = java.util.Arrays.stream(path.split("/"))
                .filter(segment -> !segment.isBlank())
                .map(SkillInstaller::encode)
                .reduce((left, right) -> left + "/" + right)
                .orElse("");
        String endpoint = "repos/%s/%s/contents%s".formatted(
                encode(source.owner()),
                encode(source.repository()),
                encodedPath.isBlank() ? "" : "/" + encodedPath);
        String ref = source.ref().isBlank() ? "" : "?ref=" + encode(source.ref());
        return URI.create(base + endpoint + ref);
    }

    private static HttpRequest request(URI uri) {
        return HttpRequest.newBuilder(uri)
                .timeout(Duration.ofSeconds(60))
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "MewCode-SkillInstaller")
                .GET()
                .build();
    }

    private static boolean isFile(JsonNode entry) {
        return entry != null && entry.isObject() && "file".equals(entry.path("type").asText());
    }

    private static Path relativePath(String rootPath, String remotePath) throws IOException {
        String normalizedRoot = rootPath == null ? "" : rootPath.strip().replace('\\', '/').replaceAll("^/+|/+$", "");
        String normalizedRemote = remotePath == null ? "" : remotePath.strip().replace('\\', '/').replaceAll("^/+", "");
        String relative = normalizedRoot.isBlank()
                ? normalizedRemote
                : normalizedRemote.startsWith(normalizedRoot + "/")
                        ? normalizedRemote.substring(normalizedRoot.length() + 1)
                        : "";
        if (relative.isBlank() || relative.contains("..")) {
            throw new IOException("远程 Skill 路径非法：" + remotePath);
        }
        return Path.of(relative);
    }

    private static String fileName(String remotePath) throws IOException {
        Path path = Path.of(remotePath).getFileName();
        if (path == null || path.toString().isBlank()) {
            throw new IOException("远程文件路径非法：" + remotePath);
        }
        return path.toString();
    }

    private static String safeInstallName(String name) {
        String normalized = name == null ? "" : name.strip().toLowerCase();
        if (!normalized.matches("[a-z0-9][a-z0-9._-]*")) {
            throw new IllegalArgumentException("Skill 安装目录名称非法：" + name);
        }
        return normalized;
    }

    private static void replaceAtomically(Path staging, Path destination, Path root) throws IOException {
        Path backup = root.resolve(".backup-" + UUID.randomUUID()).normalize();
        requireWithin(root, backup);
        boolean movedOld = false;
        try {
            if (Files.exists(destination)) {
                moveAtomically(destination, backup);
                movedOld = true;
            }
            moveAtomically(staging, destination);
            if (movedOld) {
                deleteRecursively(backup, root);
            }
        } catch (IOException exception) {
            if (movedOld && !Files.exists(destination) && Files.exists(backup)) {
                moveAtomically(backup, destination);
            }
            throw exception;
        }
    }

    private static void moveAtomically(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(source, target, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static void deleteRecursively(Path target, Path root) throws IOException {
        if (target == null || !Files.exists(target)) {
            return;
        }
        requireWithin(root, target);
        try (var paths = Files.walk(target)) {
            paths.sorted(Comparator.reverseOrder()).forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException exception) {
                    throw new DeleteFailedException(exception);
                }
            });
        } catch (DeleteFailedException exception) {
            throw exception.cause;
        }
    }

    private static void requireWithin(Path root, Path target) throws IOException {
        Path normalizedRoot = root.toAbsolutePath().normalize();
        Path normalizedTarget = target.toAbsolutePath().normalize();
        if (!normalizedTarget.startsWith(normalizedRoot)) {
            throw new IOException("安装路径超出目标目录：" + target);
        }
    }

    private static String encode(String value) {
        return URLEncoder.encode(value, java.nio.charset.StandardCharsets.UTF_8).replace("+", "%20");
    }

    private static String joinFrom(String[] segments, int index) {
        if (index >= segments.length) {
            return "";
        }
        return String.join("/", java.util.Arrays.copyOfRange(segments, index, segments.length));
    }

    private static final class DownloadStats {
        private int fileCount;
        private long totalBytes;
    }

    private static final class DeleteFailedException extends RuntimeException {
        private final IOException cause;

        private DeleteFailedException(IOException cause) {
            this.cause = cause;
        }
    }
}
