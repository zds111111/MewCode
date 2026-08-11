package com.mewcode.team;

/** Team 内队员名称重复。 */
public final class MemberExistsException extends TeamException {
    public MemberExistsException(String name) {
        super("Team 内已存在同名队员：" + name);
    }
}
