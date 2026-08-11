package com.mewcode.hook;

import java.time.Duration;
import java.util.Objects;

/** 经过加载期校验后可被引擎直接执行的一条 Hook 规则。 */
public record HookRule(
        String name,
        Event event,
        Condition condition,
        Action action,
        boolean onlyOnce,
        boolean async,
        Duration timeout,
        String source) {
    public HookRule {
        name = requireText(name, "name");
        event = Objects.requireNonNull(event, "event");
        action = Objects.requireNonNull(action, "action");
        timeout = timeout == null ? Duration.ofSeconds(30) : timeout;
        if (timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("timeout 必须大于 0");
        }
        source = Objects.requireNonNullElse(source, "");
    }

    private static String requireText(String value, String field) {
        String normalized = Objects.requireNonNull(value, field).strip();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException(field + " 不能为空");
        }
        return normalized;
    }
}
