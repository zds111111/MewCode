package com.mewcode.team;

import com.mewcode.agent.Agent;
import com.mewcode.agent.SessionRuntime;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.llm.CancellationToken;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.StreamEvent;
import com.mewcode.permission.PermissionEngine;
import com.mewcode.prompt.PromptSession;
import com.mewcode.session.SessionLoader;
import com.mewcode.subagent.Catalog;
import com.mewcode.task.Manager;
import com.mewcode.team.mailbox.Mailbox;
import com.mewcode.team.registry.AgentNameRegistry;
import com.mewcode.tool.ToolRegistry;
import com.mewcode.worktree.ExitOptions;
import com.mewcode.worktree.Worktree;
import com.mewcode.worktree.WorktreeManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

class TeamManagerTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void createsRestoresAndDeletesTeams() throws Exception {
        Path home = temporaryDirectory.resolve("home");
        Path root = temporaryDirectory.resolve("project");
        Files.createDirectories(root);
        TeamManager manager = new TeamManager(home, root, null, new Manager(), new AgentNameRegistry());

        Team first = manager.create("foo bar/baz", "first");
        Team second = manager.create("foo bar/baz", "second");

        assertEquals("foo-bar-baz", first.sanitizedName());
        assertEquals("foo-bar-baz-2", second.sanitizedName());
        assertTrue(Files.isRegularFile(first.configPath()));
        assertEquals(2, manager.list().size());

        TeamManager restored = new TeamManager(home, root, null, new Manager(), new AgentNameRegistry());
        assertTrue(restored.get("foo bar/baz").isPresent());
        assertTrue(restored.get("foo-bar-baz-2").isPresent());

        assertThrows(TeamHasActiveMembersException.class, () -> manager.delete(first.name(), false));
        manager.delete(first.name(), true);
        assertFalse(Files.exists(first.configDir()));
        assertEquals(1, manager.list().size());
    }

    @Test
    void marksCompletedMemberIdleAndNotifiesLead() throws Exception {
        Path home = temporaryDirectory.resolve("home");
        Path root = temporaryDirectory.resolve("project");
        Files.createDirectories(root);
        TeamManager manager = new TeamManager(home, root, null, new Manager(), new AgentNameRegistry());
        Team team = manager.create("demo", "test");
        team.addMember(new TeammateInfo(
                "alice",
                "task_00000001",
                "general-purpose",
                "test",
                root.toString(),
                "",
                BackendType.IN_PROCESS,
                "",
                true,
                false,
                ""));

        manager.handleTaskDone("task_00000001");

        assertEquals(Boolean.FALSE, team.memberByName("alice").orElseThrow().isActive());
        assertTrue(new Mailbox(team.mailboxDir()).read("lead").stream()
                .anyMatch(message -> message.from().equals("alice") && message.text().contains("[idle] alice")));
    }

    @Test
    void refreshesAnIdleReusedMemberBeforeItsNextTask() throws Exception {
        Path root = gitRepository(temporaryDirectory.resolve("project"));
        Path home = temporaryDirectory.resolve("home");
        WorktreeManager worktrees = new WorktreeManager(root);
        TeamManager manager = new TeamManager(
                home,
                root,
                worktrees,
                new Manager(),
                new AgentNameRegistry());
        Team team = manager.create("demo", "test");
        Worktree memberWorktree = worktrees.create("team-demo/alice", "HEAD", false);
        team.addMember(new TeammateInfo(
                "alice",
                "agent-alice",
                "general-purpose",
                "test",
                memberWorktree.path().toString(),
                memberWorktree.branch(),
                BackendType.IN_PROCESS,
                "",
                true,
                false,
                ""));

        TeamManager teammateProcess = new TeamManager(
                home,
                root,
                worktrees,
                new Manager(),
                new AgentNameRegistry());
        teammateProcess.get("demo").orElseThrow().setMemberActive("alice", false);
        assertEquals(Boolean.TRUE, team.memberByName("alice").orElseThrow().isActive());

        Files.writeString(root.resolve("DEMO.md"), "created after alice\n");
        manager.syncMemberWorktreeBeforeTask(team, team.memberByName("alice").orElseThrow());

        assertEquals(
                "created after alice\n",
                Files.readString(memberWorktree.path().resolve("DEMO.md")));
        worktrees.remove("team-demo/alice", new ExitOptions(true));
    }

    @Test
    void forkTeammatePersistsParentConversationBeforeSpawning() throws Exception {
        Path root = gitRepository(temporaryDirectory.resolve("project"));
        WorktreeManager worktrees = new WorktreeManager(root);
        Manager tasks = new Manager();
        TeamManager manager = new TeamManager(
                temporaryDirectory.resolve("home"),
                root,
                worktrees,
                tasks,
                new AgentNameRegistry());
        Team team = manager.create("fork-demo", "test");
        assumeTrue(team.backend() == BackendType.IN_PROCESS, "此单测只验证同进程 Fork 路径");
        manager.setCatalog(Catalog.load(root));
        manager.setForkTeammateEnabled(true);

        Agent owner = new Agent(
                new EndImmediatelyClient(),
                ToolRegistry.createDefault(),
                new PromptSession(),
                PermissionEngine.create(root),
                SessionRuntime.create(root, 128_000));
        ConversationManager parent = new ConversationManager();
        parent.addUserMessage("Lead 原始请求");
        parent.addAssistantMessage("Lead 已经完成初步分析");

        var result = manager.spawnTeammate(new TeamSpawnRequest(
                owner,
                team.sanitizedName(),
                "继续检查这个问题",
                "fork check",
                "",
                "",
                "alice",
                false,
                parent));

        assertFalse(result.isError(), result.content());
        TeammateInfo member = team.memberByName("alice").orElseThrow();
        assertEquals("", member.agentType());
        List<com.mewcode.conversation.Message> persisted = SessionLoader.load(Path.of(member.sessionDir()));
        assertTrue(persisted.stream().anyMatch(message -> message.content().contains("Lead 原始请求")));
        assertTrue(persisted.getLast().content().contains("继续检查这个问题"));

        tasks.stop(member.agentId());
        manager.delete(team.sanitizedName(), true);
    }

    private static Path gitRepository(Path root) throws Exception {
        Files.createDirectories(root);
        runGit(root, "init");
        runGit(root, "config", "user.email", "test@example.com");
        runGit(root, "config", "user.name", "MewCode Test");
        Files.writeString(root.resolve("README.md"), "test\n");
        runGit(root, "add", "README.md");
        runGit(root, "commit", "-m", "initial");
        return root;
    }

    private static void runGit(Path directory, String... args) throws IOException, InterruptedException {
        String[] command = new String[args.length + 3];
        command[0] = "git";
        command[1] = "-C";
        command[2] = directory.toString();
        System.arraycopy(args, 0, command, 3, args.length);
        Process process = new ProcessBuilder(command).start();
        int exit = process.waitFor();
        if (exit != 0) {
            throw new IOException(new String(process.getErrorStream().readAllBytes()));
        }
    }

    private static final class EndImmediatelyClient implements LlmClient {
        @Override
        public BlockingQueue<StreamEvent> stream(
                ConversationManager conversation,
                List<com.mewcode.llm.ToolDefinition> tools,
                List<String> systemSupplements,
                CancellationToken cancellation) {
            BlockingQueue<StreamEvent> events = new LinkedBlockingQueue<>();
            events.offer(new StreamEvent.TextDelta("done"));
            events.offer(new StreamEvent.StreamEnd("stop", 0));
            return events;
        }
    }
}
