package com.mewcode.team;

/** 请求的 Team 不存在。 */
public final class TeamNotFoundException extends TeamException {
    public TeamNotFoundException(String name) {
        super("未找到 Team：" + name);
    }
}
