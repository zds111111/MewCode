package com.mewcode;

import com.mewcode.agent.SessionRuntime;
import com.mewcode.agent.AgentTool;
import com.mewcode.cli.TeamMemberRunner;
import com.mewcode.config.AppConfig;
import com.mewcode.config.ConfigException;
import com.mewcode.config.ConfigLoader;
import com.mewcode.coordinator.Coordinator;
import com.mewcode.instructions.Loader;
import com.mewcode.hook.HookEngine;
import com.mewcode.hook.HookLoader;
import com.mewcode.memory.Manager;
import com.mewcode.mcp.McpConfigLoader;
import com.mewcode.mcp.McpManager;
import com.mewcode.permission.PermissionEngine;
import com.mewcode.session.SessionCleaner;
import com.mewcode.session.Writer;
import com.mewcode.tool.ToolRegistry;
import com.mewcode.subagent.Catalog;
import com.mewcode.task.TaskStopTool;
import com.mewcode.team.TeamManager;
import com.mewcode.team.registry.AgentNameRegistry;
import com.mewcode.team.tools.SendMessageTool;
import com.mewcode.team.tools.TaskCreateTool;
import com.mewcode.team.tools.TaskGetTool;
import com.mewcode.team.tools.TaskListTool;
import com.mewcode.team.tools.TaskUpdateTool;
import com.mewcode.team.tools.TeamCreateTool;
import com.mewcode.team.tools.TeamDeleteTool;
import com.mewcode.tui.MewCodeModel;
import com.mewcode.tui.tea.Program;
import com.mewcode.worktree.WorktreeManager;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;

public final class MewCode {
    private static final String VERSION = "0.1.0";

    private MewCode() {
    }

    public static void main(String[] args) {
        McpManager mcpManager = null;
        Thread shutdownHook = null;
        try {
            TeamMemberRunner.Arguments teamMemberArguments = TeamMemberRunner.parse(args).orElse(null);
            if (teamMemberArguments != null) {
                System.setProperty("user.dir", teamMemberArguments.worktree().toString());
            }
            AppConfig config = ConfigLoader.loadDefault();
            Path root = ConfigLoader.defaultRoot();
            String instructions = new Loader(root).load();
            Manager memoryManager = new Manager(
                    root.resolve(".mewcode").resolve("memory"),
                    Path.of(System.getProperty("user.home")).resolve(".mewcode").resolve("memory"));
            String memory = memoryManager.loadIndex();
            ToolRegistry registry = ToolRegistry.createDefault();
            mcpManager = McpManager.start(McpConfigLoader.loadConfig(root), VERSION);
            for (com.mewcode.tool.Tool tool : mcpManager.tools()) {
                registry.register(tool);
            }
            McpManager managerForHook = mcpManager;
            shutdownHook = new Thread(managerForHook::close, "mcp-shutdown");
            Runtime.getRuntime().addShutdownHook(shutdownHook);

            PermissionEngine permissionEngine = PermissionEngine.create(root);
            HookEngine hookEngine = HookLoader.load(root);
            Catalog subagentCatalog = Catalog.load(root);
            WorktreeManager worktreeManager;
            try {
                worktreeManager = new WorktreeManager(root);
                WorktreeManager cleanupManager = worktreeManager;
                Thread.ofVirtual().name("mewcode-worktree-cleaner").start(
                        () -> cleanupManager.sweepStale(Instant.now().minus(Duration.ofHours(24))));
            } catch (IOException exception) {
                System.err.println("Worktree 管理器未启用：" + exception.getMessage());
                worktreeManager = null;
            }
            com.mewcode.task.Manager taskManager = new com.mewcode.task.Manager();
            AgentNameRegistry nameRegistry = new AgentNameRegistry();
            taskManager.setNameRegistry(nameRegistry);
            TeamManager teamManager = new TeamManager(
                    Path.of(System.getProperty("user.home")),
                    root,
                    worktreeManager,
                    taskManager,
                    nameRegistry);
            teamManager.setCatalog(subagentCatalog);
            teamManager.setForkTeammateEnabled(config.features().forkTeammate());
            taskManager.onTaskDone(teamManager::handleTaskDone);
            registry.register(new TeamCreateTool(teamManager));
            registry.register(new TeamDeleteTool(teamManager));
            registry.register(new TaskCreateTool(teamManager));
            registry.register(new TaskListTool(teamManager));
            registry.register(new TaskGetTool(teamManager));
            registry.register(new TaskUpdateTool(teamManager));
            registry.register(new TaskStopTool(taskManager));
            registry.register(new SendMessageTool(teamManager));
            registry.register(new AgentTool(
                    subagentCatalog,
                    taskManager,
                    null,
                    config.effectiveEnableSubAgentBackground(),
                    worktreeManager,
                    teamManager));
            if (teamMemberArguments != null) {
                TeamMemberRunner.run(
                        teamMemberArguments,
                        config,
                        registry,
                        permissionEngine,
                        hookEngine,
                        subagentCatalog,
                        teamManager);
                return;
            }
            SessionRuntime runtime = SessionRuntime.create(
                    root,
                    config.providers().getFirst().effectiveContextWindow());
            Writer writer = Writer.create(runtime.session().sessionDirectory());
            Thread.ofVirtual()
                    .name("mewcode-session-cleaner")
                    .start(() -> SessionCleaner.cleanExpired(
                            root.resolve(".mewcode").resolve("sessions"),
                            Duration.ofDays(30)));
            MewCodeModel model = new MewCodeModel(
                    config.providers(),
                    registry,
                    permissionEngine,
                    runtime,
                    writer,
                    memoryManager,
                    instructions,
                    memory,
                    root,
                    hookEngine);
            model.setTaskManager(taskManager);
            model.setWorktreeManager(worktreeManager);
            model.setTeamManager(teamManager);
            if (Coordinator.isEnabled(config)) {
                model.configureLeadAgent(
                        Coordinator.allowedTools(),
                        Coordinator.systemPromptSuffix(),
                        true);
            }
            new Program(model).run();
        } catch (Exception exception) {
            System.err.println("配置错误：" + exception.getMessage());
            System.exit(1);
        } finally {
            if (mcpManager != null) {
                mcpManager.close();
            }
            if (shutdownHook != null) {
                try {
                    Runtime.getRuntime().removeShutdownHook(shutdownHook);
                } catch (IllegalStateException ignored) {
                    // JVM 正在关闭时，关闭钩子会自行执行。
                }
            }
        }
    }
}
