package com.mewcode.permission;

/** 权限规则和 Hook 条件共用的字符串匹配抽象。 */
public sealed interface Matcher permits ExactMatcher, GlobMatcher, RegexMatcher, NotMatcher {
    boolean matches(String value);

    String describe();
}
