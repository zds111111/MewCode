package com.mewcode.worktree;

/** SubAgent 自动清理结果。 */
public record AutoCleanupReport(boolean kept, String path, String branch) {
}
