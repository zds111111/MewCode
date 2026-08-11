package com.mewcode.team;

/** 同进程队员不得继续创建嵌套 Team 队员。 */
public final class InProcessTeammateNoSpawnException extends TeamException {
    public InProcessTeammateNoSpawnException() {
        super("同进程 Team 队员不能继续创建 Team 队员");
    }
}
