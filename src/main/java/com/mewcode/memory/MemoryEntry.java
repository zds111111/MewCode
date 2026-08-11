package com.mewcode.memory;

import java.util.Objects;

public record MemoryEntry(MemoryScope scope, Note note) {
    public MemoryEntry {
        Objects.requireNonNull(scope, "scope");
        Objects.requireNonNull(note, "note");
    }
}
