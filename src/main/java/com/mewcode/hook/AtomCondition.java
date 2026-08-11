package com.mewcode.hook;

import com.mewcode.permission.Matcher;

import java.util.Objects;

/** 对 payload 中一个字段路径应用匹配器的条件。 */
public record AtomCondition(String field, Matcher matcher) {
    public AtomCondition {
        field = Objects.requireNonNull(field, "field");
        matcher = Objects.requireNonNull(matcher, "matcher");
    }
}
