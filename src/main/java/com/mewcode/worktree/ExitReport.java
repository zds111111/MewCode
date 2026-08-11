package com.mewcode.worktree;

/** Worktree 退出结果。 */
public record ExitReport(boolean removed, String path, String branch) {
}
