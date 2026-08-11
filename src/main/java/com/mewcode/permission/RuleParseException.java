package com.mewcode.permission;

/** 权限规则字符串无法解析时抛出。 */
final class RuleParseException extends Exception {
    RuleParseException(String message) {
        super(message);
    }

    RuleParseException(String message, Throwable cause) {
        super(message, cause);
    }
}
