package com.mewcode.worktree;

import java.io.IOException;

/** 为避免丢失修改而拒绝删除 Worktree。 */
public final class WorktreeHasChangesException extends IOException {
    public WorktreeHasChangesException() {
        super("Worktree 存在未提交修改或新增提交，拒绝删除；如确认丢弃请使用 --discard");
    }
}
