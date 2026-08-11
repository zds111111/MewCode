package com.mewcode.permission;

/** 匹配表达式无法在加载期编译时抛出。 */
public final class MatcherCompileException extends Exception {
    public MatcherCompileException(String message) {
        super(message);
    }

    public MatcherCompileException(String message, Throwable cause) {
        super(message, cause);
    }
}
