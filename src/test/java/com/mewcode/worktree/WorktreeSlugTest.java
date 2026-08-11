package com.mewcode.worktree;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WorktreeSlugTest {
    @Test
    void acceptsSafeNestedNamesAndFlattensThem() {
        assertDoesNotThrow(() -> WorktreeSlug.validate("feature/a"));
        assertDoesNotThrow(() -> WorktreeSlug.validate("v1.0_a-b"));
        assertEquals("team+alice", WorktreeSlug.flatten("team/alice"));
    }

    @Test
    void rejectsTraversalAndInvalidSeparators() {
        for (String invalid : new String[] {"", "..", "../etc", "a//b", "a/b ", "/a", "a/", "a;b"}) {
            assertThrows(IllegalArgumentException.class, () -> WorktreeSlug.validate(invalid), invalid);
        }
    }
}
