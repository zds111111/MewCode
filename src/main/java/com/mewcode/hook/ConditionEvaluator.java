package com.mewcode.hook;

/** 复用权限 Matcher 对事件 payload 的字段路径执行条件求值。 */
public final class ConditionEvaluator {
    private ConditionEvaluator() {
    }

    public static boolean evaluate(Condition condition, Payload payload) {
        if (condition == null) {
            return true;
        }
        return switch (condition.mode()) {
            case ALL_OF -> condition.atoms().stream()
                    .allMatch(atom -> atom.matcher().matches(payload.getByPath(atom.field())));
            case ANY_OF -> condition.atoms().stream()
                    .anyMatch(atom -> atom.matcher().matches(payload.getByPath(atom.field())));
        };
    }
}
