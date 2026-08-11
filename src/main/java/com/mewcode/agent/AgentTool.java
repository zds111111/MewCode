package com.mewcode.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.llm.LlmClient;
import com.mewcode.prompt.PromptSession;
import com.mewcode.subagent.Catalog;
import com.mewcode.subagent.Definition;
import com.mewcode.task.Manager;
import com.mewcode.team.BackendType;
import com.mewcode.team.TeamHook;
import com.mewcode.team.TeamSpawnRequest;
import com.mewcode.tool.Filter;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolContext;
import com.mewcode.tool.ToolExecutionResult;
import com.mewcode.worktree.WorktreeManager;

import java.util.List;
import java.util.Map;
import java.time.Duration;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.FutureTask;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** 由主 Agent 调用，用于启动具名角色或 Fork 子 Agent。 */
public final class AgentTool implements Tool {
    private static final ObjectMapper JSON = new ObjectMapper();
    static final Duration AUTO_BACKGROUND_TIMEOUT = Duration.ofSeconds(120);
    private final Catalog catalog;
    private final Manager taskManager;
    private final boolean backgroundEnabled;
    private final WorktreeManager worktreeManager;
    private final TeamHook teamHook;
    private volatile Agent parent;

    public AgentTool(
            Catalog catalog,
            Manager taskManager,
            Agent parent,
            boolean backgroundEnabled,
            WorktreeManager worktreeManager) {
        this(catalog, taskManager, parent, backgroundEnabled, worktreeManager, null);
    }

    public AgentTool(
            Catalog catalog,
            Manager taskManager,
            Agent parent,
            boolean backgroundEnabled,
            WorktreeManager worktreeManager,
            TeamHook teamHook) {
        this.catalog = catalog;
        this.taskManager = taskManager;
        this.parent = parent;
        this.backgroundEnabled = backgroundEnabled;
        this.worktreeManager = worktreeManager;
        this.teamHook = teamHook;
    }

    public void setParent(Agent parent) {
        this.parent = parent;
    }

    @Override
    public String name() {
        return "Agent";
    }

    @Override
    public String description() {
        String types = String.join(", ", catalog.list().stream().map(Definition::name).toList());
        return "启动独立上下文的子 Agent。可用角色：" + types
                + "；isolation 可按本次任务选择 worktree、none 或 inherit。";
    }

    @Override
    public Map<String, Object> schema() {
        return Map.of(
                "type", "object",
                "properties", Map.of(
                        "prompt", Map.of("type", "string", "description", "分配给子 Agent 的任务"),
                        "description", Map.of("type", "string", "description", "任务的简短说明"),
                        "subagent_type", Map.of("type", "string", "description", "角色名称，省略时使用 Fork"),
                        "model", Map.of("type", "string", "description", "provider 原生模型 ID；inherit 表示继承"),
                        "isolation", Map.of(
                                "type", "string",
                                "enum", List.of("inherit", "none", "worktree"),
                                "description", "工作目录隔离方式；省略或 inherit 时使用角色定义"),
                        "run_in_background", Map.of("type", "boolean", "description", "是否立即转入后台"),
                        "name", Map.of("type", "string", "description", "后台任务名称"),
                        "teamName", Map.of("type", "string", "description", "目标 Team；非空时创建 Team 队员")),
                "required", List.of("prompt", "description"),
                "additionalProperties", false);
    }

    @Override
    public boolean readOnly() {
        return false;
    }

    @Override
    public ToolExecutionResult execute(JsonNode arguments) {
        Agent owner = parent;
        if (owner == null) {
            return ToolExecutionResult.error("主 Agent 尚未初始化");
        }
        String prompt = text(arguments, "prompt");
        String description = text(arguments, "description");
        if (prompt.isBlank() || description.isBlank()) {
            return ToolExecutionResult.error("Agent 工具需要非空 prompt 和 description");
        }
        String teamName = text(arguments, "teamName");
        if (!teamName.isBlank()) {
            if (teamHook == null) {
                return ToolExecutionResult.error("Team 功能尚未初始化");
            }
            if (ToolContext.current().teammate()
                    .filter(context -> context.backendType() == BackendType.IN_PROCESS)
                    .isPresent()) {
                return ToolExecutionResult.error("同进程 Team 队员不能继续创建 Team 队员");
            }
            return teamHook.spawnTeammate(new TeamSpawnRequest(
                    owner,
                    teamName,
                    prompt,
                    description,
                    text(arguments, "subagent_type"),
                    text(arguments, "model"),
                    text(arguments, "name"),
                    arguments.path("run_in_background").asBoolean(false),
                    Agent.currentToolConversation()));
        }
        String type = text(arguments, "subagent_type");
        Definition definition = type.isBlank()
                ? catalog.forkDefinition()
                : catalog.resolve(type).orElse(null);
        if (definition == null) {
            return ToolExecutionResult.error("未知 subagent_type：" + type);
        }
        ConversationManager parentConversation = Agent.currentToolConversation();
        if (parentConversation != null && Fork.isForkContext(parentConversation.getMessages())) {
            return ToolExecutionResult.error("Fork 子 Agent 不能再次启动 Agent");
        }
        boolean isolated;
        try {
            isolated = usesWorktreeIsolation(definition, text(arguments, "isolation"));
        } catch (IllegalArgumentException exception) {
            return ToolExecutionResult.error(exception.getMessage());
        }
        boolean requestedBackground = arguments.path("run_in_background").asBoolean(false);
        boolean background = !isolated && (definition.isFork() || definition.background() || requestedBackground);
        if (background && !backgroundEnabled) {
            return ToolExecutionResult.error("当前配置已禁用子 Agent 后台运行");
        }

        List<String> allowed = Filter.applyAgentToolFilter(new Filter.Params(
                owner.toolRegistry().names(),
                definition.source(),
                background,
                definition.tools(),
                definition.disallowedTools(),
                false));
        String requestedModel = text(arguments, "model");
        String model = !requestedModel.isBlank() && !"inherit".equalsIgnoreCase(requestedModel)
                ? requestedModel
                : definition.model();
        LlmClient childClient;
        try {
            childClient = owner.childClientFor(model);
        } catch (IllegalArgumentException | IllegalStateException exception) {
            return ToolExecutionResult.error(exception.getMessage());
        }

        ConversationManager conversation = definition.isFork()
                ? ConversationManager.fromMessages(
                Fork.buildForkedMessages(parentConversation == null ? List.of() : parentConversation.getMessages(), prompt),
                null,
                null)
                : new ConversationManager();
        String runTask = definition.isFork() ? "" : prompt;
        Agent child = new Agent(
                childClient,
                owner.toolRegistry(),
                new PromptSession(),
                owner.permissionEngine(),
                com.mewcode.agent.SessionRuntime.createDefault(),
                null,
                new com.mewcode.llm.CancellationToken(),
                owner.hookEngine(),
                new Agent.AgentOptions(
                        allowed,
                        definition.systemPrompt(),
                        definition.maxTurns(),
                        definition.permissionMode(),
                        definition.dontAsk(),
                        null));
        String name = text(arguments, "name");
        if (isolated) {
            if (worktreeManager == null) {
                return ToolExecutionResult.error("Worktree 管理器未启用，无法运行 isolation: worktree 子 Agent");
            }
            return new AgentWorktreeRunner(worktreeManager).run(owner, child, conversation, runTask);
        }
        if (background) {
            String id = taskManager.launch(child, conversation, name, prompt, runTask);
            return ToolExecutionResult.ok("{\"task_id\":\"" + id + "\",\"status\":\"async_launched\"}");
        }
        return runForeground(child, conversation, name, prompt, runTask);
    }

    static boolean usesWorktreeIsolation(Definition definition, String requestedIsolation) {
        String requested = requestedIsolation == null ? "" : requestedIsolation.strip();
        return switch (requested) {
            case "", "inherit" -> "worktree".equals(definition.isolation());
            case "worktree" -> true;
            case "none" -> false;
            default -> throw new IllegalArgumentException(
                    "未知 isolation：" + requested + "；可选值为 inherit、none、worktree");
        };
    }

    private ToolExecutionResult runForeground(
            Agent child,
            ConversationManager conversation,
            String name,
            String initialTask,
            String runTask) {
        AtomicBoolean cancelFlag = new AtomicBoolean();
        BlockingQueue<AgentEvent> childEvents = new LinkedBlockingQueue<>();
        BlockingQueue<AgentEvent> parentEvents = Agent.currentToolEvents();
        FutureTask<String> running = new FutureTask<>(
                () -> child.runToCompletion(cancelFlag, conversation, runTask, childEvents));
        Thread.ofVirtual().name("mewcode-subagent-foreground").start(running);
        long deadline = System.nanoTime() + AUTO_BACKGROUND_TIMEOUT.toNanos();
        try {
            while (!running.isDone()) {
                AgentEvent event = childEvents.poll(50, TimeUnit.MILLISECONDS);
                forwardToParent(event, parentEvents);
                if (System.nanoTime() >= deadline) {
                    String id = taskManager.adoptRunning(
                            child, conversation, name, initialTask, cancelFlag, running, childEvents);
                    return ToolExecutionResult.ok(
                            "{\"task_id\":\"" + id + "\",\"status\":\"timed_out_to_background\"}");
                }
            }
            drain(childEvents, parentEvents);
            return ToolExecutionResult.ok(running.get());
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            cancelFlag.set(true);
            return ToolExecutionResult.error("子 Agent 已中断");
        } catch (ExecutionException exception) {
            Throwable cause = exception.getCause();
            return ToolExecutionResult.error(cause == null || cause.getMessage() == null
                    ? "子 Agent 执行失败"
                    : cause.getMessage());
        }
    }

    private static void drain(BlockingQueue<AgentEvent> source, BlockingQueue<AgentEvent> target) {
        if (target == null) {
            return;
        }
        AgentEvent event;
        while ((event = source.poll()) != null) {
            forwardToParent(event, target);
        }
    }

    private static void forwardToParent(AgentEvent event, BlockingQueue<AgentEvent> target) {
        if (event != null && target != null && !(event instanceof AgentEvent.Done)) {
            target.offer(event);
        }
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isTextual() ? value.asText().strip() : "";
    }
}
