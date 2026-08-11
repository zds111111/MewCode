package com.mewcode.permission;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MatchersTest {
    @Test
    void supportsExactRegexNotAndGlobMatchers() throws Exception {
        Matcher exact = Matchers.compile("=git status", true);
        Matcher regex = Matchers.compile("~^npm (install|test)$", true);
        Matcher invertedExact = Matchers.compile("!=foo", true);
        Matcher invertedRegex = Matchers.compile("!~^rm", true);
        Matcher invertedGlob = Matchers.compile("!git *", true);

        assertTrue(exact.matches("git status"));
        assertFalse(exact.matches("git status -s"));
        assertTrue(regex.matches("npm install"));
        assertFalse(regex.matches("npm run dev"));
        assertFalse(invertedExact.matches("foo"));
        assertTrue(invertedExact.matches("bar"));
        assertFalse(invertedRegex.matches("rm -rf ."));
        assertTrue(invertedRegex.matches("ls -lh"));
        assertFalse(invertedGlob.matches("git status"));
        assertTrue(invertedGlob.matches("npm install"));
    }

    @Test
    void rejectsEmptyAndInvalidRegexExpressions() {
        assertThrows(MatcherCompileException.class, () -> Matchers.compile("", true));
        assertThrows(MatcherCompileException.class, () -> Matchers.compile("~[invalid", true));
        assertThrows(MatcherCompileException.class, () -> Matchers.compile("!", true));
    }
}
