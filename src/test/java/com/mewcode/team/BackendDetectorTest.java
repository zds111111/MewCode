package com.mewcode.team;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BackendDetectorTest {
    @Test
    void selectsBackendsByTheDocumentedPriority() {
        assertEquals(BackendType.TMUX, detect(Map.of("TMUX", "session"), List.of()));
        assertEquals(BackendType.ITERM2, detect(Map.of("TERM_PROGRAM", "iTerm.app"), List.of("it2", "tmux")));
        assertEquals(BackendType.TMUX, detect(Map.of(), List.of("tmux")));
        assertEquals(BackendType.IN_PROCESS, detect(Map.of(), List.of()));
    }

    private static BackendType detect(Map<String, String> environment, List<String> binaries) {
        return BackendDetector.detect(
                environment::get,
                binary -> binaries.contains(binary) ? Optional.of(Path.of(binary)) : Optional.empty());
    }
}
