package com.mewcode.command;

import java.io.IOException;
import java.util.List;

/** 命令层使用的 Worktree 能力，避免反向依赖 TUI 实现。 */
public interface WorktreeAccessor {
    CreateResult create(String name) throws IOException;

    List<WorktreeSummary> list();

    String enter(String name) throws IOException;

    void exit(boolean remove, boolean discard) throws IOException;

    void remove(String name, boolean discard) throws IOException;

    record CreateResult(String path, String branch) {
    }

    record WorktreeSummary(String name, String path, String branch, boolean active, boolean manual) {
    }
}
