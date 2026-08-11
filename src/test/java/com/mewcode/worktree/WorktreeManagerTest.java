package com.mewcode.worktree;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorktreeManagerTest {
    @Test
    void createsEntersProtectsAndDeletesWorktree() throws Exception {
        Path root = gitRepository();
        WorktreeManager manager = new WorktreeManager(root);

        Worktree worktree = manager.create("team/alice", "HEAD", true);
        assertTrue(Files.isDirectory(worktree.path()));
        assertEquals("worktree-team+alice", worktree.branch());
        assertEquals("team+alice", worktree.path().getFileName().toString());

        Path originalCwd = Path.of("").toAbsolutePath().normalize();
        WorktreeSession session = manager.enter("team/alice");
        assertEquals(originalCwd.toString(), session.originalCwd());
        assertNotNull(manager.currentSession());
        assertTrue(Files.isRegularFile(root.resolve(".mewcode/worktree_session.json")));

        Files.writeString(worktree.path().resolve("changed.txt"), "changed");
        assertThrows(WorktreeHasChangesException.class,
                () -> manager.exit("team/alice", ExitAction.REMOVE, new ExitOptions(false)));
        assertTrue(Files.isDirectory(worktree.path()));

        manager.exit("team/alice", ExitAction.REMOVE, new ExitOptions(true));
        assertFalse(Files.exists(worktree.path()));
        assertEquals("null", Files.readString(root.resolve(".mewcode/worktree_session.json")).strip());
    }

    @Test
    void keepsManualWorktreeDuringAutomaticCleanup() throws Exception {
        Path root = gitRepository();
        WorktreeManager manager = new WorktreeManager(root);
        Worktree worktree = manager.create("manual", "HEAD", true);

        AutoCleanupReport report = manager.autoCleanup("manual");

        assertTrue(report.kept());
        assertTrue(Files.isDirectory(worktree.path()));
        manager.remove("manual", new ExitOptions(true));
    }

    @Test
    void syncsNewLeadFilesAndPreservesMemberChanges() throws Exception {
        Path root = gitRepository();
        WorktreeManager manager = new WorktreeManager(root);
        Worktree worktree = manager.create("team/alice", "HEAD", false);

        Files.writeString(root.resolve("DEMO.md"), "lead file\n");
        WorktreeManager restored = new WorktreeManager(root);
        WorktreeSyncReport first = restored.syncFromRepository(worktree.path());

        assertEquals(1, first.copiedFiles());
        assertEquals("lead file\n", Files.readString(worktree.path().resolve("DEMO.md")));

        Files.writeString(root.resolve("README.md"), "lead update\n");
        WorktreeSyncReport second = restored.syncFromRepository(worktree.path());

        assertEquals(1, second.updatedFiles());
        assertEquals("lead update\n", Files.readString(worktree.path().resolve("README.md")));

        Files.writeString(worktree.path().resolve("README.md"), "member update\n");
        Files.writeString(root.resolve("README.md"), "new lead update\n");
        WorktreeSyncReport third = restored.syncFromRepository(worktree.path());

        assertEquals(1, third.skippedModifiedFiles());
        assertEquals("member update\n", Files.readString(worktree.path().resolve("README.md")));
        manager.remove("team/alice", new ExitOptions(true));
    }

    private static Path gitRepository() throws Exception {
        Path root = Files.createTempDirectory("mewcode-worktree-test");
        run(root, "init");
        run(root, "config", "user.email", "test@example.com");
        run(root, "config", "user.name", "MewCode Test");
        Files.writeString(root.resolve("README.md"), "test\n");
        run(root, "add", "README.md");
        run(root, "commit", "-m", "initial");
        return root;
    }

    private static void run(Path directory, String... args) throws IOException, InterruptedException {
        ProcessBuilder builder = GitHelper.process(directory, args);
        Process process = builder.start();
        int exit = process.waitFor();
        if (exit != 0) {
            throw new IOException(new String(process.getErrorStream().readAllBytes()));
        }
    }
}
