package com.mewcode.memory;

public enum MemoryScope {
    PROJECT("项目级"),
    USER("用户级");

    private final String label;

    MemoryScope(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
