package com.mewcode.cli;

import com.mewcode.agent.Agent;
import com.mewcode.agent.AgentEvent;
import com.mewcode.agent.SessionRuntime;
import com.mewcode.compact.state.SessionContext;
import com.mewcode.config.AppConfig;
import com.mewcode.config.ProviderConfig;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.hook.HookEngine;
import com.mewcode.llm.CancellationToken;
import com.mewcode.llm.LlmClient;
import com.mewcode.permission.Mode;
import com.mewcode.permission.PermissionEngine;
import com.mewcode.prompt.PromptBuilder;
import com.mewcode.prompt.PromptSession;
import com.mewcode.session.SessionLoader;
import com.mewcode.session.Writer;
import com.mewcode.subagent.Catalog;
import com.mewcode.subagent.Definition;
import com.mewcode.team.Team;
import com.mewcode.team.TeamManager;
import com.mewcode.team.TeammateContext;
import com.mewcode.team.mailbox.Mailbox;
import com.mewcode.team.mailbox.Message;
import com.mewcode.team.mailbox.MessageType;
import com.mewcode.tool.Filter;
import com.mewcode.tool.ToolContext;
import com.mewcode.tool.ToolRegistry;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/** pane 后端队员的无 TUI 自治循环。 */
public final class TeamMemberRunner {
    private static final Object WAKE_SIGNAL = new Object();

    private TeamMemberRunner() {
    }

    public static Optional<Arguments> parse(String[] values) {
        if (values == null || values.length == 0) {
            return Optional.empty();
        }
        boolean teamMember = false;
        String team = "";
        String member = "";
        String agentId = "";
        String sessionDir = "";
        String worktree = "";
        String agentType = "";
        String model = "";
        boolean planMode = false;
        for (int index = 0; index < values.length; index++) {
            String value = values[index];
            switch (value) {
                case "--team-member" -> teamMember = true;
                case "--team" -> team = next(values, ++index, value);
                case "--member" -> member = next(values, ++index, value);
                case "--agent-id" -> agentId = next(values, ++index, value);
                case "--session-dir" -> sessionDir = next(values, ++index, value);
                case "--worktree" -> worktree = next(values, ++index, value);
                case "--agent-type" -> agentType = next(values, ++index, value);
                case "--model" -> model = next(values, ++index, value);
                case "--plan-mode" -> planMode = true;
                default -> {
                    if (teamMember) {
                        throw new IllegalArgumentException("未知 Team 队员参数：" + value);
                    }
                }
            }
        }
        if (!teamMember) {
            return Optional.empty();
        }
        if (team.isBlank() || member.isBlank() || agentId.isBlank() || sessionDir.isBlank() || worktree.isBlank()) {
            throw new IllegalArgumentException(
                    "--team-member 需要 --team、--member、--agent-id、--session-dir 和 --worktree");
        }
        return Optional.of(new Arguments(
                team,
                member,
                agentId,
                Path.of(sessionDir).toAbsolutePath().normalize(),
                Path.of(worktree).toAbsolutePath().normalize(),
                agentType,
                model,
                planMode));
    }

    public static void run(
            Arguments arguments,
            AppConfig config,
            ToolRegistry registry,
            PermissionEngine permissionEngine,
            HookEngine hookEngine,
            Catalog catalog,
            TeamManager teamManager) throws Exception {
        Team team = teamManager.get(arguments.teamName())
                .orElseThrow(() -> new IllegalArgumentException("未找到 Team：" + arguments.teamName()));
        if (team.memberByName(arguments.memberName()).isEmpty()) {
            throw new IllegalArgumentException("Team 中不存在成员：" + arguments.memberName());
        }
        Definition definition = arguments.agentType().isBlank()
                ? catalog.forkDefinition()
                : catalog.resolve(arguments.agentType()).orElseThrow(
                        () -> new IllegalArgumentException("未找到队员角色：" + arguments.agentType()));
        ProviderConfig provider = provider(config, arguments.model());
        SessionRuntime runtime = sessionRuntime(arguments.worktree(), arguments.sessionDirectory(), provider);
        Writer writer = Files.isRegularFile(arguments.sessionDirectory().resolve("conversation.jsonl"))
                ? Writer.open(arguments.sessionDirectory())
                : Writer.create(arguments.sessionDirectory());
        writer.setModel(provider.model());
        ConversationManager conversation = ConversationManager.fromMessages(
                Files.isRegularFile(arguments.sessionDirectory().resolve("conversation.jsonl"))
                        ? SessionLoader.load(arguments.sessionDirectory())
                        : List.of(),
                writer::onAppend,
                writer::onReplace);
        Mailbox mailbox = new Mailbox(team.mailboxDir());
        TeammateContext teammate = new TeammateContext(
                team.sanitizedName(),
                arguments.memberName(),
                arguments.agentId(),
                team.backend(),
                () -> {
                    try {
                        return mailbox.readUnread(arguments.agentId());
                    } catch (IOException exception) {
                        throw new UncheckedIOException(exception);
                    }
                },
                indices -> {
                    try {
                        mailbox.markRead(arguments.agentId(), indices);
                    } catch (IOException exception) {
                        throw new UncheckedIOException(exception);
                    }
                });
        Agent agent = new Agent(
                LlmClient.create(provider, PromptBuilder.buildStableSystemPrompt()),
                registry,
                new PromptSession(),
                permissionEngine,
                runtime,
                null,
                new CancellationToken(),
                hookEngine,
                new Agent.AgentOptions(
                        Filter.applyAgentToolFilter(new Filter.Params(
                                registry.names(),
                                definition.source(),
                                false,
                                definition.tools(),
                                definition.disallowedTools(),
                                true)),
                        definition.systemPrompt()
                                + "\n\n"
                                + TeamManager.teamSystemPromptSuffix()
                                + "\n\n"
                                + teamContext(team, arguments),
                        definition.maxTurns(),
                        arguments.planMode() ? Mode.PLAN : definition.permissionMode(),
                        true,
                        provider));
        agent.setToolContext(ToolContext.root()
                .withCwd(arguments.worktree())
                .withTeammate(teammate));
        BlockingQueue<Object> wakeQueue = new LinkedBlockingQueue<>(1);
        startStdinWatcher(wakeQueue);
        try {
            while (Files.isDirectory(team.mailboxDir())) {
                List<Message> unread = mailbox.readUnread(arguments.agentId()).messages();
                if (unread.isEmpty()) {
                    wakeQueue.poll(2, TimeUnit.SECONDS);
                    continue;
                }
                if (unread.stream().anyMatch(message -> message.type() == MessageType.SHUTDOWN_REQUEST)) {
                    mailbox.markRead(arguments.agentId(), mailbox.readUnread(arguments.agentId()).indices());
                    break;
                }
                team.setMemberActive(arguments.memberName(), true);
                String prompt = unread.stream()
                        .filter(message -> message.type() == MessageType.TEXT)
                        .map(Message::text)
                        .reduce((ignored, latest) -> latest)
                        .orElse("请处理 Team 的新消息。");
                BlockingQueue<AgentEvent> events = new LinkedBlockingQueue<>();
                Thread printer = Thread.ofVirtual().name("mewcode-team-member-events").start(
                        () -> printEvents(events));
                try {
                    agent.runToCompletion(new AtomicBoolean(), conversation, prompt, events);
                } finally {
                    printer.join(TimeUnit.SECONDS.toMillis(2));
                    teamManager.handleTaskDone(arguments.agentId());
                }
            }
        } finally {
            writer.close();
        }
    }

    private static SessionRuntime sessionRuntime(Path worktree, Path sessionDirectory, ProviderConfig provider)
            throws IOException {
        SessionRuntime runtime = SessionRuntime.create(worktree, provider.effectiveContextWindow());
        String sessionId = sessionDirectory.getFileName().toString();
        if (Files.isDirectory(sessionDirectory)) {
            runtime.replaceSession(SessionContext.open(worktree, sessionId));
        }
        return runtime;
    }

    private static ProviderConfig provider(AppConfig config, String model) {
        ProviderConfig configured = config.providers().getFirst();
        return model == null || model.isBlank() || "inherit".equalsIgnoreCase(model)
                ? configured
                : configured.withModel(model);
    }

    private static void startStdinWatcher(BlockingQueue<Object> wakeQueue) {
        Thread.ofVirtual().name("mewcode-team-member-stdin").start(() -> {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(System.in))) {
                while (reader.readLine() != null) {
                    wakeQueue.offer(WAKE_SIGNAL);
                }
            } catch (IOException ignored) {
                // pane 的标准输入关闭后继续依赖邮箱轮询即可。
            }
        });
    }

    private static void printEvents(BlockingQueue<AgentEvent> events) {
        try {
            while (true) {
                AgentEvent event = events.take();
                System.out.println(formatEvent(event));
                if (event instanceof AgentEvent.Done || event instanceof AgentEvent.Failed) {
                    return;
                }
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        }
    }

    static String formatEvent(AgentEvent event) {
        if (event instanceof AgentEvent.Decision decision) {
            return decision.kind() == AgentEvent.DecisionKind.FINAL_RESPONSE
                    ? "[decision] 直接回复"
                    : "[decision] 调用工具 " + String.join("、", decision.toolNames());
        }
        return String.valueOf(event);
    }

    private static String teamContext(Team team, Arguments arguments) {
        String members = team.members().stream()
                .map(member -> member.name() + "(" + member.agentType() + ")")
                .collect(java.util.stream.Collectors.joining(", "));
        return """
                <team-context>
                team: %s
                你的成员名: %s
                你的 agentId: %s
                worktree 目录: %s
                当前团队成员: %s
                </team-context>
                """.formatted(
                team.name(),
                arguments.memberName(),
                arguments.agentId(),
                arguments.worktree(),
                members);
    }

    private static String next(String[] values, int index, String flag) {
        if (index >= values.length || values[index].isBlank()) {
            throw new IllegalArgumentException(flag + " 缺少值");
        }
        return values[index];
    }

    public record Arguments(
            String teamName,
            String memberName,
            String agentId,
            Path sessionDirectory,
            Path worktree,
            String agentType,
            String model,
            boolean planMode) {
        public Arguments {
            teamName = teamName == null ? "" : teamName;
            memberName = memberName == null ? "" : memberName;
            agentId = agentId == null ? "" : agentId;
            agentType = agentType == null ? "" : agentType;
            model = model == null ? "" : model;
        }
    }
}
