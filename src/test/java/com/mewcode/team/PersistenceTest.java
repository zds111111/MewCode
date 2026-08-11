package com.mewcode.team;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class PersistenceTest {
    @Test
    void sanitizesTeamNamesForDirectoryUse() {
        assertEquals("foo-bar-baz", Persistence.sanitize("foo bar/baz"));
        assertEquals("alpha", Persistence.sanitize("---alpha---"));
        assertEquals("", Persistence.sanitize(" / "));
    }
}
