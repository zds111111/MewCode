package com.mewcode.memory;

import java.util.List;

public record MemoryListing(List<MemoryEntry> entries, List<String> warnings) {
    public MemoryListing {
        entries = entries == null ? List.of() : List.copyOf(entries);
        warnings = warnings == null ? List.of() : List.copyOf(warnings);
    }

    public static MemoryListing empty() {
        return new MemoryListing(List.of(), List.of());
    }
}
