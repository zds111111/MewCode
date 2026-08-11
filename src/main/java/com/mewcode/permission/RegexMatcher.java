package com.mewcode.permission;

import java.util.Objects;
import java.util.regex.Pattern;

/** 使用 Java 正则表达式搜索输入字符串的匹配器。 */
public record RegexMatcher(Pattern compiled, String source) implements Matcher {
    public RegexMatcher {
        compiled = Objects.requireNonNull(compiled, "compiled");
        source = Objects.requireNonNull(source, "source");
    }

    @Override
    public boolean matches(String value) {
        return compiled.matcher(value == null ? "" : value).find();
    }

    @Override
    public String describe() {
        return "~" + source;
    }
}
