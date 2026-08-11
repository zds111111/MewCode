package com.mewcode.worktree;

/** 一次主工作树到成员 Worktree 同步的结果。 */
public record WorktreeSyncReport(
        int copiedFiles,
        int updatedFiles,
        int skippedModifiedFiles) {

    public WorktreeSyncReport {
        if (copiedFiles < 0 || updatedFiles < 0 || skippedModifiedFiles < 0) {
            throw new IllegalArgumentException("同步统计不能为负数");
        }
    }

    public int changedFiles() {
        return copiedFiles + updatedFiles;
    }
}
