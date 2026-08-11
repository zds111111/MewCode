package com.mewcode.worktree;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;

/** 管理同一仓库中的 Worktree 生命周期。 */
public final class WorktreeManager {
    private static final List<String> DEFAULT_SYMLINK_DIRECTORIES = List.of("node_modules", ".venv", "vendor");

    private final Path repoRoot;
    private final Path worktreeDirectory;
    private final Path sessionFile;
    private final ReentrantLock lock = new ReentrantLock();
    private final Map<String, Worktree> active = new HashMap<>();
    private final Set<String> creating = new HashSet<>();
    private WorktreeSession currentSession;

    public WorktreeManager(Path repoRoot) throws IOException {
        this.repoRoot = repoRoot.toAbsolutePath().normalize();
        String resolvedRoot = GitHelper.run(this.repoRoot, "rev-parse", "--show-toplevel");
        if (!this.repoRoot.equals(Path.of(resolvedRoot).toAbsolutePath().normalize())) {
            throw new IOException("Worktree 根目录必须是 Git 仓库根目录：" + this.repoRoot);
        }
        try {
            GitHelper.run(this.repoRoot, "worktree", "list");
        } catch (IOException exception) {
            throw new IOException("当前 Git 不支持 worktree；需要 Git 2.5 或更高版本", exception);
        }
        worktreeDirectory = this.repoRoot.resolve(".mewcode").resolve("worktrees");
        sessionFile = this.repoRoot.resolve(".mewcode").resolve("worktree_session.json");
        Files.createDirectories(worktreeDirectory);
        loadSession();
        restoreActive();
    }

    public Worktree create(String name, String baseRef, boolean manual) throws IOException {
        WorktreeSlug.validate(name);
        String flat = WorktreeSlug.flatten(name);
        Path path = worktreeDirectory.resolve(flat).toAbsolutePath().normalize();
        String branch = "worktree-" + flat;
        lock.lock();
        try {
            if (active.containsKey(name) || !creating.add(name)) {
                throw new IOException("Worktree 已存在：" + name);
            }
            if (Files.exists(path)) {
                String sha = GitHelper.resolveHeadShaFromFs(path)
                        .orElseThrow(() -> new IOException("无法从已有 Worktree 恢复 HEAD：" + path));
                Worktree restored = new Worktree(name, path, branch, baseRef, sha, Instant.now(), manual);
                active.put(name, restored);
                creating.remove(name);
                return restored;
            }
        } finally {
            lock.unlock();
        }

        try {
            try {
                GitHelper.run(repoRoot, "worktree", "add", "-B", branch, path.toString(), baseRef);
            } catch (IOException exception) {
                removeResidualDirectory(path);
                throw exception;
            }
            PostCreationSetup.run(repoRoot, path, DEFAULT_SYMLINK_DIRECTORIES);
            String sha = GitHelper.run(path, "rev-parse", "HEAD");
            Worktree created = new Worktree(name, path, branch, baseRef, sha, Instant.now(), manual);
            lock.lock();
            try {
                active.put(name, created);
                return created;
            } finally {
                lock.unlock();
            }
        } finally {
            lock.lock();
            creating.remove(name);
            lock.unlock();
        }
    }

    public WorktreeSession enter(String name) throws IOException {
        Worktree worktree = requireWorktree(name);
        String branch = safeGit("rev-parse", "--abbrev-ref", "HEAD");
        String head = safeGit("rev-parse", "HEAD");
        WorktreeSession session = new WorktreeSession(
                Path.of("").toAbsolutePath().normalize().toString(),
                worktree.path().toString(),
                worktree.name(),
                branch,
                head,
                UUID.randomUUID().toString(),
                false);
        lock.lock();
        try {
            if (currentSession != null) {
                throw new IOException("请先退出当前 Worktree：" + currentSession.worktreeName());
            }
            currentSession = session;
            SessionStore.save(sessionFile, session);
            return session;
        } finally {
            lock.unlock();
        }
    }

    public ExitReport exit(String name, ExitAction action, ExitOptions options) throws IOException {
        lock.lock();
        try {
            if (currentSession == null || !currentSession.worktreeName().equals(name)) {
                throw new IOException("只能退出当前已进入的 Worktree");
            }
        } finally {
            lock.unlock();
        }
        ExitReport report = action == ExitAction.REMOVE
                ? removeInternal(name, options == null ? new ExitOptions(false) : options)
                : reportFor(name, false);
        lock.lock();
        try {
            currentSession = null;
            SessionStore.clear(sessionFile);
        } finally {
            lock.unlock();
        }
        return report;
    }

    public void remove(String name, ExitOptions options) throws IOException {
        ExitOptions effectiveOptions = options == null ? new ExitOptions(false) : options;
        boolean removingCurrent;
        lock.lock();
        try {
            removingCurrent = currentSession != null && currentSession.worktreeName().equals(name);
        } finally {
            lock.unlock();
        }
        if (removingCurrent) {
            exit(name, ExitAction.REMOVE, effectiveOptions);
        } else {
            removeInternal(name, effectiveOptions);
        }
    }

    public AutoCleanupReport autoCleanup(String name) throws IOException {
        Worktree worktree = requireWorktree(name);
        if (worktree.manual() || GitHelper.hasWorktreeChanges(worktree.path(), worktree.headCommit())) {
            return new AutoCleanupReport(true, worktree.path().toString(), worktree.branch());
        }
        removeInternal(name, new ExitOptions(true));
        return new AutoCleanupReport(false, worktree.path().toString(), worktree.branch());
    }

    public List<String> sweepStale(Instant cutoff) {
        List<String> removed = new ArrayList<>();
        try (Stream<Path> paths = Files.list(worktreeDirectory)) {
            paths.filter(Files::isDirectory).forEach(path -> sweepOne(path, cutoff, removed));
        } catch (IOException exception) {
            System.err.println("worktree: 扫描过期目录失败：" + exception.getMessage());
        }
        return List.copyOf(removed);
    }

    public List<Worktree> list() {
        lock.lock();
        try {
            return active.values().stream().sorted(Comparator.comparing(Worktree::name)).toList();
        } finally {
            lock.unlock();
        }
    }

    public Optional<Worktree> get(String name) {
        lock.lock();
        try {
            return Optional.ofNullable(active.get(name));
        } finally {
            lock.unlock();
        }
    }

    /**
     * 将主工作树当前的文件状态同步到指定 Worktree。
     *
     * <p>同步只补齐或更新成员没有本地修改的普通文件，避免覆盖队员自己的工作。
     * `.git` 和 `.mewcode` 属于仓库元数据，不进入同步范围。</p>
     */
    public WorktreeSyncReport syncFromRepository(String name) throws IOException {
        Worktree worktree = requireWorktree(name);
        return syncFromRepository(worktree.path());
    }

    /**
     * 使用已持久化的 Worktree 路径同步主工作树，供重启后恢复的 Team 成员使用。
     */
    public WorktreeSyncReport syncFromRepository(Path worktreePath) throws IOException {
        Path targetRoot = worktreePath.toAbsolutePath().normalize();
        if (!targetRoot.startsWith(worktreeDirectory.toAbsolutePath().normalize())
                || !Files.isDirectory(targetRoot)) {
            throw new IOException("Worktree 路径无效：" + targetRoot);
        }
        Path metadataRoot = repoRoot.resolve(".git").toAbsolutePath().normalize();
        Path mewcodeRoot = repoRoot.resolve(".mewcode").toAbsolutePath().normalize();
        int copied = 0;
        int updated = 0;
        int skippedModified = 0;

        try (Stream<Path> paths = Files.walk(repoRoot)) {
            for (Path source : paths.sorted().toList()) {
                Path normalizedSource = source.toAbsolutePath().normalize();
                if (normalizedSource.equals(repoRoot)
                        || normalizedSource.startsWith(metadataRoot)
                        || normalizedSource.startsWith(mewcodeRoot)
                        || Files.isSymbolicLink(source)
                        || !Files.isRegularFile(source)) {
                    continue;
                }

                Path relative = repoRoot.relativize(normalizedSource);
                Path destination = targetRoot.resolve(relative).normalize();
                if (!destination.startsWith(targetRoot)
                        || Files.isSymbolicLink(destination)
                        || Files.isDirectory(destination)) {
                    continue;
                }

                if (!Files.exists(destination)) {
                    Files.createDirectories(destination.getParent());
                    Files.copy(source, destination, StandardCopyOption.COPY_ATTRIBUTES);
                    copied++;
                    continue;
                }
                if (Files.mismatch(source, destination) == -1) {
                    continue;
                }

                String gitPath = relative.toString();
                if (!isTracked(targetRoot, gitPath) || hasLocalChanges(targetRoot, gitPath)) {
                    skippedModified++;
                    continue;
                }
                Files.copy(source, destination, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.COPY_ATTRIBUTES);
                updated++;
            }
        }
        return new WorktreeSyncReport(copied, updated, skippedModified);
    }

    public WorktreeSession currentSession() {
        lock.lock();
        try {
            return currentSession;
        } finally {
            lock.unlock();
        }
    }

    private void loadSession() throws IOException {
        try {
            currentSession = SessionStore.load(sessionFile).orElse(null);
        } catch (IOException exception) {
            System.err.println("worktree: session 文件无效，已清空：" + exception.getMessage());
            SessionStore.clear(sessionFile);
            currentSession = null;
        }
        if (currentSession != null && !Files.isDirectory(Path.of(currentSession.worktreePath()))) {
            System.err.println("worktree: session Worktree 已不存在，已清空");
            SessionStore.clear(sessionFile);
            currentSession = null;
        }
    }

    private void restoreActive() throws IOException {
        try (Stream<Path> paths = Files.list(worktreeDirectory)) {
            for (Path path : paths.filter(Files::isDirectory).toList()) {
                String flat = path.getFileName().toString();
                GitHelper.resolveHeadShaFromFs(path).ifPresent(sha -> active.put(
                        flat.replace('+', '/'),
                        new Worktree(flat.replace('+', '/'), path.toAbsolutePath().normalize(),
                                "worktree-" + flat, "HEAD", sha, Instant.EPOCH, false)));
            }
        }
    }

    private ExitReport removeInternal(String name, ExitOptions options) throws IOException {
        Worktree worktree = requireWorktree(name);
        if (!options.discardChanges() && GitHelper.hasWorktreeChanges(worktree.path(), worktree.headCommit())) {
            throw new WorktreeHasChangesException();
        }
        GitHelper.run(repoRoot, "worktree", "remove", "--force", worktree.path().toString());
        try {
            Thread.sleep(100);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IOException("删除 Worktree 被中断", exception);
        }
        GitHelper.run(repoRoot, "branch", "-D", worktree.branch());
        lock.lock();
        try {
            active.remove(name);
        } finally {
            lock.unlock();
        }
        return new ExitReport(true, worktree.path().toString(), worktree.branch());
    }

    private Worktree requireWorktree(String name) throws IOException {
        lock.lock();
        try {
            Worktree worktree = active.get(name);
            if (worktree == null) {
                throw new IOException("未知 Worktree：" + name);
            }
            return worktree;
        } finally {
            lock.unlock();
        }
    }

    private ExitReport reportFor(String name, boolean removed) throws IOException {
        Worktree worktree = requireWorktree(name);
        return new ExitReport(removed, worktree.path().toString(), worktree.branch());
    }

    private String safeGit(String... args) {
        try {
            return GitHelper.run(repoRoot, args);
        } catch (IOException ignored) {
            return "";
        }
    }

    private static boolean isTracked(Path worktree, String relativePath) {
        try {
            GitHelper.run(worktree, "ls-files", "--error-unmatch", "--", relativePath);
            return true;
        } catch (IOException ignored) {
            return false;
        }
    }

    private static boolean hasLocalChanges(Path worktree, String relativePath) {
        return hasDiff(worktree, "diff", "--quiet", "--", relativePath)
                || hasDiff(worktree, "diff", "--cached", "--quiet", "--", relativePath);
    }

    private static boolean hasDiff(Path worktree, String... args) {
        try {
            GitHelper.run(worktree, args);
            return false;
        } catch (IOException ignored) {
            // `git diff --quiet` 的非零退出码表示存在差异；命令异常时同样保守地保留成员文件。
            return true;
        }
    }

    private void sweepOne(Path path, Instant cutoff, List<String> removed) {
        String name = path.getFileName().toString();
        if (!WorktreeNaming.EPHEMERAL_PATTERN.matcher(name).matches()) {
            return;
        }
        try {
            FileTime modified = Files.getLastModifiedTime(path);
            if (modified.toInstant().isAfter(cutoff)) {
                return;
            }
            WorktreeSession session = currentSession();
            if (session != null && path.toAbsolutePath().normalize().equals(
                    Path.of(session.worktreePath()).toAbsolutePath().normalize())) {
                return;
            }
            String sha = GitHelper.resolveHeadShaFromFs(path).orElse("HEAD");
            if (GitHelper.hasWorktreeChanges(path, sha)) {
                return;
            }
            if (!GitHelper.run(path, "rev-list", "--max-count=1", "HEAD", "--not", "--remotes").isBlank()) {
                return;
            }
            if (get(name).isEmpty()) {
                lock.lock();
                try {
                    active.put(name, new Worktree(name, path.toAbsolutePath().normalize(), "worktree-" + name,
                            "HEAD", sha, Instant.EPOCH, false));
                } finally {
                    lock.unlock();
                }
            }
            remove(name, new ExitOptions(true));
            removed.add(name);
        } catch (Exception ignored) {
            // 任意异常均保留目录，避免清理误删。
        }
    }

    private void removeResidualDirectory(Path path) {
        Path target = path.toAbsolutePath().normalize();
        if (!target.startsWith(worktreeDirectory.toAbsolutePath().normalize())) {
            return;
        }
        try (Stream<Path> paths = Files.walk(target)) {
            paths.sorted(Comparator.reverseOrder()).forEach(candidate -> {
                try {
                    Files.deleteIfExists(candidate);
                } catch (IOException ignored) {
                    // 原始 git 错误更有价值，残留目录留给用户检查。
                }
            });
        } catch (IOException ignored) {
            // 同上。
        }
    }
}
