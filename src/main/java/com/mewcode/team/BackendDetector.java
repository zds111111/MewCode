package com.mewcode.team;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/** 按固定优先级检测一次 Team 的执行后端。 */
public final class BackendDetector {
    private BackendDetector() {
    }

    public static BackendType detect() {
        return detect(System::getenv, BackendDetector::findOnPath);
    }

    static BackendType detect(Environment environment, BinaryFinder finder) {
        if (environment.get("TMUX") != null) {
            return BackendType.TMUX;
        }
        if ("iTerm.app".equals(environment.get("TERM_PROGRAM")) && finder.find("it2").isPresent()) {
            return BackendType.ITERM2;
        }
        return finder.find("tmux").isPresent() ? BackendType.TMUX : BackendType.IN_PROCESS;
    }

    private static Optional<Path> findOnPath(String binary) {
        String path = System.getenv("PATH");
        if (path == null || path.isBlank()) {
            return Optional.empty();
        }
        for (String entry : path.split(java.util.regex.Pattern.quote(File.pathSeparator))) {
            Path candidate = Path.of(entry).resolve(binary);
            if (Files.isExecutable(candidate)) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    @FunctionalInterface
    interface Environment {
        String get(String name);
    }

    @FunctionalInterface
    interface BinaryFinder {
        Optional<Path> find(String name);
    }
}
