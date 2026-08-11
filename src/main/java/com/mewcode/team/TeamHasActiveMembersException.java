package com.mewcode.team;

/** 删除 Team 时仍存在活动成员。 */
public final class TeamHasActiveMembersException extends TeamException {
    public TeamHasActiveMembersException(String name) {
        super("Team 仍有活动成员，不能删除：" + name);
    }
}
