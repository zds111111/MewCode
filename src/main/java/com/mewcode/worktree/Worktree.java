package com.mewcode.worktree;

import java.nio.file.Path;
import java.time.Instant;

/** 一个已创建 Worktree 的元数据。 */
public record Worktree(
        String name,
        Path path,
        String branch,
        String basedOn,
        String headCommit,
        Instant created,
        boolean manual) {
}
