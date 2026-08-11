package com.mewcode.hook;

import java.util.List;
import java.util.Objects;

/** Hook 的可选条件表达式。 */
public record Condition(CombineMode mode, List<AtomCondition> atoms) {
    public Condition {
        mode = Objects.requireNonNull(mode, "mode");
        atoms = List.copyOf(Objects.requireNonNull(atoms, "atoms"));
    }
}
