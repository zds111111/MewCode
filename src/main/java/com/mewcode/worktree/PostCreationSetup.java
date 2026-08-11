package com.mewcode.worktree;

import java.io.IOException;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;

/** 创建后可失败的本地环境复原步骤。 */
final class PostCreationSetup {
    private PostCreationSetup() {
    }

    static void run(Path repoRoot, Path worktreePath, List<String> symlinkDirectories) {
        runStep("复制本地配置", () -> copyConfigs(repoRoot, worktreePath));
        runStep("配置 git hooks", () -> configureHooks(repoRoot, worktreePath));
        runStep("软链接大目录", () -> linkDirectories(repoRoot, worktreePath, symlinkDirectories));
        runStep("复制 include 文件", () -> copyIncludedFiles(repoRoot, worktreePath));
    }

    private static void copyConfigs(Path root, Path worktree) throws IOException {
        for (String name : List.of(".mewcode/config.yaml", ".mewcode/settings.local.yaml")) {
            Path source = root.resolve(name);
            Path target = worktree.resolve(name);
            if (Files.isRegularFile(source) && !Files.exists(target)) {
                Files.createDirectories(target.getParent());
                Files.copy(source, target);
            }
        }
    }

    private static void configureHooks(Path root, Path worktree) throws IOException {
        Path husky = root.resolve(".husky");
        String configured = Files.isDirectory(husky)
                ? husky.toAbsolutePath().normalize().toString()
                : GitHelper.run(root, "config", "--get", "core.hooksPath");
        if (!configured.isBlank()) {
            GitHelper.run(worktree, "config", "core.hooksPath", configured);
        }
    }

    private static void linkDirectories(Path root, Path worktree, List<String> directories) throws IOException {
        for (String name : directories) {
            Path source = root.resolve(name);
            Path target = worktree.resolve(name);
            if (Files.exists(source) && !Files.exists(target)) {
                Files.createSymbolicLink(target, source.toAbsolutePath().normalize());
            }
        }
    }

    private static void copyIncludedFiles(Path root, Path worktree) throws IOException {
        Path include = root.resolve(".worktreeinclude");
        if (!Files.isRegularFile(include)) {
            return;
        }
        List<String> patterns = Files.readAllLines(include).stream()
                .map(String::strip)
                .filter(line -> !line.isBlank() && !line.startsWith("#"))
                .toList();
        if (patterns.isEmpty()) {
            return;
        }
        for (String listed : GitHelper.run(root, "ls-files", "--others", "--ignored",
                "--exclude-standard").lines().toList()) {
            Path relative = Path.of(listed);
            boolean matches = patterns.stream().anyMatch(pattern ->
                    FileSystems.getDefault().getPathMatcher("glob:" + pattern).matches(relative));
            if (matches) {
                Path source = root.resolve(relative);
                Path target = worktree.resolve(relative);
                if (Files.isRegularFile(source)) {
                    Files.createDirectories(target.getParent());
                    Files.copy(source, target, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    private static void runStep(String name, ThrowingRunnable action) {
        try {
            action.run();
        } catch (Exception exception) {
            System.err.println("worktree: " + name + "失败：" + exception.getMessage());
        }
    }

    @FunctionalInterface
    private interface ThrowingRunnable {
        void run() throws Exception;
    }
}
