package com.mewcode.permission;

import java.util.Objects;

/** 复用既有路径或命令通配语义的匹配器。 */
public record GlobMatcher(String pattern, boolean command) implements Matcher {
    public GlobMatcher {
        pattern = Objects.requireNonNull(pattern, "pattern");
    }

    @Override
    public boolean matches(String value) {
        return command
                ? GlobMatch.matchCommand(pattern, value)
                : GlobMatch.matchPath(pattern, value);
    }

    @Override
    public String describe() {
        return pattern;
    }
}
