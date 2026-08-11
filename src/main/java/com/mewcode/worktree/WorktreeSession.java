package com.mewcode.worktree;

import com.fasterxml.jackson.annotation.JsonProperty;

/** 当前手动进入的 Worktree 会话。 */
public record WorktreeSession(
        @JsonProperty("original_cwd") String originalCwd,
        @JsonProperty("worktree_path") String worktreePath,
        @JsonProperty("worktree_name") String worktreeName,
        @JsonProperty("original_branch") String originalBranch,
        @JsonProperty("original_head_commit") String originalHeadCommit,
        @JsonProperty("session_id") String sessionId,
        @JsonProperty("hook_based") boolean hookBased) {
}
