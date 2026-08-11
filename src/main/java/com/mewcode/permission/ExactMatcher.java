package com.mewcode.permission;

import java.util.Objects;

/** 要求整个输入字符串完全相等的匹配器。 */
public record ExactMatcher(String value) implements Matcher {
    public ExactMatcher {
        value = Objects.requireNonNull(value, "value");
    }

    @Override
    public boolean matches(String input) {
        return value.equals(input == null ? "" : input);
    }

    @Override
    public String describe() {
        return "=" + value;
    }
}
