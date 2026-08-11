package com.mewcode.tui;

import com.mewcode.command.WorktreeAccessor;
import com.mewcode.worktree.ExitAction;
import com.mewcode.worktree.ExitOptions;
import com.mewcode.worktree.WorktreeManager;
import com.mewcode.worktree.WorktreeSession;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;

/** 将 WorktreeManager 适配给命令 UI。 */
final class TuiWorktreeAccessor implements WorktreeAccessor {
    private final WorktreeManager manager;
    private final Consumer<Path> activeCwd;

    TuiWorktreeAccessor(WorktreeManager manager, Consumer<Path> activeCwd) {
        this.manager = manager;
        this.activeCwd = activeCwd;
    }

    @Override
    public CreateResult create(String name) throws IOException {
        var worktree = manager.create(name, "HEAD", true);
        return new CreateResult(worktree.path().toString(), worktree.branch());
    }

    @Override
    public List<WorktreeSummary> list() {
        String current = manager.currentSession() == null ? "" : manager.currentSession().worktreeName();
        return manager.list().stream().map(worktree -> new WorktreeSummary(
                worktree.name(),
                worktree.path().toString(),
                worktree.branch(),
                worktree.name().equals(current),
                worktree.manual())).toList();
    }

    @Override
    public String enter(String name) throws IOException {
        WorktreeSession session = manager.enter(name);
        Path path = Path.of(session.worktreePath()).toAbsolutePath().normalize();
        activeCwd.accept(path);
        return path.toString();
    }

    @Override
    public void exit(boolean remove, boolean discard) throws IOException {
        WorktreeSession session = manager.currentSession();
        if (session == null) {
            throw new IOException("当前没有已进入的 Worktree");
        }
        manager.exit(session.worktreeName(), remove ? ExitAction.REMOVE : ExitAction.KEEP, new ExitOptions(discard));
        activeCwd.accept(Path.of(session.originalCwd()).toAbsolutePath().normalize());
    }

    @Override
    public void remove(String name, boolean discard) throws IOException {
        WorktreeSession session = manager.currentSession();
        manager.remove(name, new ExitOptions(discard));
        if (session != null && session.worktreeName().equals(name)) {
            activeCwd.accept(Path.of(session.originalCwd()).toAbsolutePath().normalize());
        }
    }
}
