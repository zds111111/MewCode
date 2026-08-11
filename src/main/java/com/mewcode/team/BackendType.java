package com.mewcode.team;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonValue;

import java.util.Arrays;

/** Team 队员的执行后端类型。 */
public enum BackendType {
    TMUX("tmux"),
    ITERM2("iterm2"),
    IN_PROCESS("in-process");

    private final String wireValue;

    BackendType(String wireValue) {
        this.wireValue = wireValue;
    }

    @JsonValue
    public String wireValue() {
        return wireValue;
    }

    @JsonCreator
    public static BackendType fromWire(String value) {
        return Arrays.stream(values())
                .filter(candidate -> candidate.wireValue.equalsIgnoreCase(value))
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("未知 Team 后端：" + value));
    }
}
