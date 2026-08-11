package com.mewcode.worktree;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** Git 子进程和 Worktree 元数据的最小封装。 */
final class GitHelper {
    private GitHelper() {
    }

    static String run(Path directory, String... args) throws IOException {
        ProcessBuilder builder = process(directory, args);
        Process child = builder.start();
        try {
            String stdout = new String(child.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            String stderr = new String(child.getErrorStream().readAllBytes(), StandardCharsets.UTF_8).strip();
            int exit = child.waitFor();
            if (exit != 0) {
                throw new IOException(stderr.isBlank() ? "git 命令退出码为 " + exit : stderr);
            }
            return stdout;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IOException("git 命令被中断", exception);
        }
    }

    static ProcessBuilder process(Path directory, String... args) {
        List<String> command = new ArrayList<>();
        command.add("git");
        for (String arg : args) {
            command.add(arg);
        }
        ProcessBuilder builder = new ProcessBuilder(command);
        builder.directory(directory.toAbsolutePath().normalize().toFile());
        builder.environment().put("GIT_TERMINAL_PROMPT", "0");
        builder.environment().put("GIT_ASKPASS", "");
        builder.redirectInput(ProcessBuilder.Redirect.from(
                Path.of(System.getProperty("os.name", "").startsWith("Windows") ? "NUL" : "/dev/null").toFile()));
        return builder;
    }

    static boolean hasWorktreeChanges(Path path, String baseCommit) {
        try {
            if (!run(path, "status", "--porcelain").isBlank()) {
                return true;
            }
            return Integer.parseInt(run(path, "rev-list", "--count", baseCommit + "..HEAD")) > 0;
        } catch (Exception exception) {
            return true;
        }
    }

    static Optional<String> resolveHeadShaFromFs(Path worktreePath) {
        try {
            Path pointer = worktreePath.resolve(".git");
            if (!Files.isRegularFile(pointer)) {
                return Optional.empty();
            }
            String line = Files.readString(pointer, StandardCharsets.UTF_8).strip();
            if (!line.startsWith("gitdir:")) {
                return Optional.empty();
            }
            Path gitDir = Path.of(line.substring("gitdir:".length()).strip());
            if (!gitDir.isAbsolute()) {
                gitDir = worktreePath.resolve(gitDir).normalize();
            }
            String head = Files.readString(gitDir.resolve("HEAD"), StandardCharsets.UTF_8).strip();
            if (head.startsWith("ref:")) {
                return Optional.of(Files.readString(
                        gitDir.resolve(head.substring("ref:".length()).strip()),
                        StandardCharsets.UTF_8).strip());
            }
            return Optional.of(head);
        } catch (Exception exception) {
            return Optional.empty();
        }
    }
}
