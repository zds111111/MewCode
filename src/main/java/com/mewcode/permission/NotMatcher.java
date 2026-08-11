package com.mewcode.permission;

import java.util.Objects;

/** 对任意其他匹配器结果取反的匹配器。 */
public record NotMatcher(Matcher inner) implements Matcher {
    public NotMatcher {
        inner = Objects.requireNonNull(inner, "inner");
    }

    @Override
    public boolean matches(String value) {
        return !inner.matches(value);
    }

    @Override
    public String describe() {
        return "!" + inner.describe();
    }
}
