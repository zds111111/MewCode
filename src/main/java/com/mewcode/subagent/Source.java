package com.mewcode.subagent;

/** 子 Agent 定义的来源层级。后加载的层级可以覆盖前面的同名定义。 */
public enum Source {
    BUILTIN,
    USER,
    PROJECT,
    PLUGIN;

    @Override
    public String toString() {
        return switch (this) {
            case BUILTIN -> "builtin";
            case USER -> "user";
            case PROJECT -> "project";
            case PLUGIN -> "plugin";
        };
    }
}
