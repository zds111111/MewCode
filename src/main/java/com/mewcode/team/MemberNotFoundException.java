package com.mewcode.team;

/** Team 内不存在指定队员。 */
public final class MemberNotFoundException extends TeamException {
    public MemberNotFoundException(String name) {
        super("Team 内未找到队员：" + name);
    }
}
