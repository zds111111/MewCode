package com.mewcode.team.tools;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.task.Manager;
import com.mewcode.team.BackendType;
import com.mewcode.team.Team;
import com.mewcode.team.TeamManager;
import com.mewcode.team.TeammateContext;
import com.mewcode.team.TeammateInfo;
import com.mewcode.team.mailbox.Mailbox;
import com.mewcode.team.registry.AgentNameRegistry;
import com.mewcode.tool.ToolContext;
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

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CollaborationToolsTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void teammatesCanManageSharedTasksAndDeliverMailboxMessages() throws Exception {
        Manager taskManager = new Manager();
        AgentNameRegistry registry = new AgentNameRegistry();
        TeamManager manager = new TeamManager(
                temporaryDirectory.resolve("home"),
                temporaryDirectory.resolve("project"),
                null,
                taskManager,
                registry);
        Team team = manager.create("demo", "test");
        team.addMember(new TeammateInfo(
                "alice",
                "alice-id",
                "general-purpose",
                "test-model",
                temporaryDirectory.toString(),
                "",
                BackendType.IN_PROCESS,
                "",
                false,
                false,
                ""));
        team.addMember(new TeammateInfo(
                "bob",
                "bob-id",
                "general-purpose",
                "test-model",
                temporaryDirectory.toString(),
                "",
                BackendType.IN_PROCESS,
                "",
                false,
                false,
                ""));
        registry.register("alice", "alice-id");
        registry.register("bob", "bob-id");

        ToolRegistry tools = new ToolRegistry();
        tools.register(new TaskCreateTool(manager));
        tools.register(new TaskGetTool(manager));
        tools.register(new TaskListTool(manager));
        tools.register(new TaskUpdateTool(manager));
        tools.register(new SendMessageTool(manager));
        ObjectMapper json = new ObjectMapper();
        ToolContext context = ToolContext.root()
                .withTeammate(new TeammateContext("demo", "alice", "alice-id", BackendType.IN_PROCESS));

        var blocker = tools.execute("TaskCreate", """
                {"title":"先完成检查"}""", context);
        assertFalse(blocker.isError());
        String blockerId = json.readTree(blocker.content()).get("taskId").asText();

        var dependent = tools.execute("TaskCreate", """
                {"title":"依赖检查的任务","blockedBy":["%s"]}""".formatted(blockerId), context);
        assertFalse(dependent.isError());
        String dependentId = json.readTree(dependent.content()).get("taskId").asText();

        var beforeCompletion = tools.execute("TaskList", "{}", context);
        assertFalse(beforeCompletion.isError());
        assertTrue(beforeCompletion.content().contains("\"isReady\":false"));

        var completed = tools.execute("TaskUpdate", """
                {"taskId":"%s","status":"completed"}""".formatted(blockerId), context);
        assertFalse(completed.isError());
        var afterCompletion = tools.execute("TaskGet",
                """
                        {"taskId":"%s"}""".formatted(dependentId),
                context);
        assertFalse(afterCompletion.isError());
        assertTrue(afterCompletion.content().contains("\"blockedBy\""));
        assertTrue(tools.execute("TaskList", "{}", context).content().contains("\"isReady\":true"));

        var sent = tools.execute("SendMessage", """
                {"to":"bob","content":"请开始处理任务"}""", context);
        assertFalse(sent.isError());
        assertTrue(sent.content().contains("bob-id"));
        assertTrue(new Mailbox(team.mailboxDir()).read("bob-id").stream()
                .anyMatch(message -> message.text().equals("请开始处理任务") && !message.read()));

        var broadcast = tools.execute("SendMessage", """
                {"to":"*","content":"同步进度"}""", context);
        assertFalse(broadcast.isError());
        assertTrue(new Mailbox(team.mailboxDir()).read("lead").stream()
                .anyMatch(message -> message.text().equals("同步进度")));
        assertTrue(new Mailbox(team.mailboxDir()).read("bob-id").stream()
                .anyMatch(message -> message.text().equals("同步进度")));
    }

    @Test
    void sendingToAnIdleMemberRefreshesItsWorktreeBeforeDelivery() throws Exception {
        Path root = gitRepository(temporaryDirectory.resolve("project"));
        WorktreeManager worktrees = new WorktreeManager(root);
        TeamManager manager = new TeamManager(
                temporaryDirectory.resolve("home"),
                root,
                worktrees,
                new Manager(),
                new AgentNameRegistry());
        Team team = manager.create("demo", "test");
        Worktree aliceWorktree = worktrees.create("team-demo/alice", "HEAD", false);
        team.addMember(new TeammateInfo(
                "alice",
                "alice-id",
                "general-purpose",
                "test-model",
                aliceWorktree.path().toString(),
                aliceWorktree.branch(),
                BackendType.IN_PROCESS,
                "",
                false,
                false,
                ""));
        Files.writeString(root.resolve("DEMO.md"), "available to alice\n");

        ToolRegistry tools = new ToolRegistry();
        tools.register(new SendMessageTool(manager));
        var result = tools.execute("SendMessage", """
                {"to":"alice","content":"please read DEMO.md"}""", ToolContext.root());

        assertFalse(result.isError(), result.content());
        assertEquals(
                "available to alice\n",
                Files.readString(aliceWorktree.path().resolve("DEMO.md")));
        assertTrue(new Mailbox(team.mailboxDir()).read("alice-id").stream()
                .anyMatch(message -> message.text().equals("please read DEMO.md")));
        worktrees.remove("team-demo/alice", new ExitOptions(true));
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
}
