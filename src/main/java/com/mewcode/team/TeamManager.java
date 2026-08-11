package com.mewcode.team;

import com.mewcode.agent.Agent;
import com.mewcode.agent.Fork;
import com.mewcode.agent.SessionRuntime;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.llm.CancellationToken;
import com.mewcode.permission.Mode;
import com.mewcode.prompt.PromptSession;
import com.mewcode.session.Writer;
import com.mewcode.subagent.Catalog;
import com.mewcode.subagent.Definition;
import com.mewcode.team.backend.Backend;
import com.mewcode.team.backend.BackendFactory;
import com.mewcode.team.backend.SpawnRequest;
import com.mewcode.team.backend.SpawnResult;
import com.mewcode.team.mailbox.Mailbox;
import com.mewcode.team.mailbox.Message;
import com.mewcode.team.mailbox.MessageType;
import com.mewcode.task.Manager;
import com.mewcode.team.registry.AgentNameRegistry;
import com.mewcode.tool.Filter;
import com.mewcode.tool.ToolContext;
import com.mewcode.tool.ToolExecutionResult;
import com.mewcode.worktree.ExitOptions;
import com.mewcode.worktree.Worktree;
import com.mewcode.worktree.WorktreeManager;
import com.mewcode.worktree.WorktreeSyncReport;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Stream;

/** 管理单个 MewCode 进程内的全部 Team 生命周期。 */
public final class TeamManager implements TeamHook {
    private final ReentrantLock lock = new ReentrantLock();
    private final Map<String, Team> teams = new LinkedHashMap<>();
    private final Path teamsDirectory;
    private final Path projectRoot;
    private final WorktreeManager worktreeManager;
    private final Manager taskManager;
    private final AgentNameRegistry registry;
    private volatile Catalog catalog;
    private volatile boolean forkTeammateEnabled;

    public TeamManager(
            Path homeDirectory,
            Path projectRoot,
            WorktreeManager worktreeManager,
            Manager taskManager,
            AgentNameRegistry registry) throws IOException {
        this.teamsDirectory = homeDirectory.toAbsolutePath().normalize().resolve(".mewcode").resolve("teams");
        this.projectRoot = projectRoot.toAbsolutePath().normalize();
        this.worktreeManager = worktreeManager;
        this.taskManager = taskManager;
        this.registry = registry;
        Files.createDirectories(teamsDirectory);
        restore();
    }

    public Team create(String name, String description) throws IOException {
        String sanitized = Persistence.sanitize(name);
        if (sanitized.isBlank()) {
            throw new IllegalArgumentException("Team 名称不包含可用于路径的字符");
        }
        lock.lock();
        try {
            String uniqueName = nextAvailableName(sanitized);
            Path configDirectory = teamsDirectory.resolve(uniqueName);
            Files.createDirectories(configDirectory.resolve("mailbox"));
            Team team = new Team(
                    name,
                    uniqueName,
                    "lead",
                    BackendDetector.detect(),
                    description,
                    Instant.now(),
                    List.of(new TeammateInfo(
                            "lead",
                            "lead",
                            "",
                            "",
                            projectRoot.toString(),
                            "",
                            BackendType.IN_PROCESS,
                            "",
                            null,
                            false,
                            "")),
                    configDirectory);
            Persistence.atomicWriteJson(team.configPath(), team.snapshot());
            teams.put(uniqueName, team);
            return team;
        } finally {
            lock.unlock();
        }
    }

    public Optional<Team> get(String name) {
        String sanitized = Persistence.sanitize(name);
        lock.lock();
        try {
            return Optional.ofNullable(teams.get(sanitized));
        } finally {
            lock.unlock();
        }
    }

    public List<Team> list() {
        lock.lock();
        try {
            return teams.values().stream().sorted(Comparator.comparing(Team::createdAt)).toList();
        } finally {
            lock.unlock();
        }
    }

    public void delete(String name, boolean force) throws IOException {
        Team team;
        lock.lock();
        try {
            team = teams.get(Persistence.sanitize(name));
            if (team == null) {
                throw new TeamNotFoundException(name);
            }
            if (!force && team.members().stream().anyMatch(member -> !Boolean.FALSE.equals(member.isActive()))) {
                throw new TeamHasActiveMembersException(team.name());
            }
        } finally {
            lock.unlock();
        }

        List<IOException> failures = new ArrayList<>();
        for (TeammateInfo member : team.members()) {
            if (member.name().equals("lead")) {
                continue;
            }
            cleanMemberResources(team, member, failures);
            registry.unregister(member.name());
        }
        deleteTree(team.configDir(), failures);

        lock.lock();
        try {
            teams.remove(team.sanitizedName());
        } finally {
            lock.unlock();
        }
        if (!failures.isEmpty()) {
            IOException failure = new IOException("删除 Team 时部分资源清理失败：" + team.name());
            failures.forEach(failure::addSuppressed);
            throw failure;
        }
    }

    /** 停止指定 Team 成员，但保留其 Worktree 和会话以便后续人工检查。 */
    public void killMember(String memberName) throws IOException {
        for (Team team : list()) {
            TeammateInfo member = team.memberByName(memberName).orElse(null);
            if (member == null || "lead".equals(member.name())) {
                continue;
            }
            if (member.backendType() == BackendType.IN_PROCESS) {
                taskManager.stop(member.agentId());
            } else {
                BackendFactory.create(member.backendType()).kill(member.paneId(), member.agentId());
            }
            team.setMemberActive(member.name(), false);
            return;
        }
        throw new MemberNotFoundException(memberName);
    }

    public Path teamsDirectory() {
        return teamsDirectory;
    }

    public Manager taskManager() {
        return taskManager;
    }

    public AgentNameRegistry registry() {
        return registry;
    }

    public void setCatalog(Catalog catalog) {
        this.catalog = catalog;
    }

    /** 设置是否允许创建继承 Lead 对话历史的 Fork 队员。 */
    public void setForkTeammateEnabled(boolean enabled) {
        forkTeammateEnabled = enabled;
    }

    /** 后台队员结束时将其标记为空闲，并向对应 Lead 投递一条通知。 */
    public void handleTaskDone(String agentId) {
        if (agentId == null || agentId.isBlank()) {
            return;
        }
        String memberName = taskManager.get(agentId).map(com.mewcode.task.BackgroundTask::name).orElse("");
        for (Team team : list()) {
            TeammateInfo member = team.memberByAgentId(agentId).orElseGet(
                    () -> memberName.isBlank() ? null : team.memberByName(memberName).orElse(null));
            if (member == null || "lead".equals(member.name())) {
                continue;
            }
            try {
                team.setMemberActive(member.name(), false);
                new Mailbox(team.mailboxDir()).write(
                        team.leadAgentId(),
                        new Message(
                                member.name(),
                                "[idle] " + member.name() + " (reason: available)",
                                0,
                                false,
                                "",
                                MessageType.TEXT,
                                "",
                                null));
            } catch (IOException exception) {
                System.err.println("team: 写入队员空闲通知失败：" + safeMessage(exception));
            }
            return;
        }
    }

    /** 读取并消费所有 Team Lead 邮箱中的未读消息。 */
    public List<LeadMessage> pollLeadMailboxes() {
        List<LeadMessage> result = new ArrayList<>();
        for (Team team : list()) {
            try {
                Mailbox mailbox = new Mailbox(team.mailboxDir());
                var unread = mailbox.readUnread(team.leadAgentId());
                if (unread.messages().isEmpty()) {
                    continue;
                }
                for (Message message : unread.messages()) {
                    result.add(new LeadMessage(
                            team.sanitizedName(),
                            message.from(),
                            message.type(),
                            message.text(),
                            message.timestamp()));
                }
                mailbox.markRead(team.leadAgentId(), unread.indices());
            } catch (IOException exception) {
                System.err.println("team: 读取 Lead 邮箱失败：" + safeMessage(exception));
            }
        }
        return List.copyOf(result);
    }

    public record LeadMessage(
            String teamName,
            String from,
            MessageType type,
            String text,
            long timestamp) {
    }

    @Override
    public ToolExecutionResult spawnTeammate(TeamSpawnRequest request) {
        if (catalog == null) {
            return ToolExecutionResult.error("Team 子 Agent 角色目录尚未初始化");
        }
        if (worktreeManager == null) {
            return ToolExecutionResult.error("Worktree 管理器未启用，无法创建 Team 队员");
        }
        Team team = get(request.teamName()).orElse(null);
        if (team == null) {
            return ToolExecutionResult.error(new TeamNotFoundException(request.teamName()).getMessage());
        }
        Definition definition = resolveDefinition(request);
        if (definition == null) {
            return ToolExecutionResult.error("Team 队员必须指定有效 subagent_type");
        }
        String memberName = nextMemberName(team, request.memberName());
        Worktree worktree;
        try {
            worktree = worktreeManager.create("team-" + team.sanitizedName() + "/" + memberName, "HEAD", false);
            syncWorktreeBeforeTask(team, memberName);
        } catch (IOException | IllegalArgumentException exception) {
            return ToolExecutionResult.error("创建队员 Worktree 失败：" + safeMessage(exception));
        }

        try {
            Agent owner = request.owner();
            String model = requestedModel(request.model(), definition);
            List<String> allowed = Filter.applyAgentToolFilter(new Filter.Params(
                    owner.toolRegistry().names(),
                    definition.source(),
                    false,
                    definition.tools(),
                    definition.disallowedTools(),
                    true));
            SessionRuntime runtime = SessionRuntime.create(worktree.path(), owner.contextWindow());
            String agentId = "agent-%014x".formatted(ThreadLocalRandom.current().nextLong() & Long.MAX_VALUE);
            boolean planModeRequired = definition.permissionMode() == Mode.PLAN;
            Mailbox mailbox = new Mailbox(team.mailboxDir());
            Agent child = new Agent(
                    owner.childClientFor(model),
                    owner.toolRegistry(),
                    new PromptSession(),
                    owner.permissionEngine(),
                    runtime,
                    null,
                    new CancellationToken(),
                    owner.hookEngine(),
                    new Agent.AgentOptions(
                            allowed,
                            definition.systemPrompt()
                                    + "\n\n"
                                    + teamSystemPromptSuffix()
                                    + "\n\n"
                                    + buildTeamContextReminder(team, memberName, agentId),
                            definition.maxTurns(),
                            definition.permissionMode(),
                            true,
                            null));
            child.setToolContext(ToolContext.root()
                    .withCwd(worktree.path())
                    .withTeammate(new TeammateContext(
                            team.sanitizedName(),
                            memberName,
                            agentId,
                            team.backend(),
                            () -> {
                                try {
                                    return mailbox.readUnread(agentId);
                                } catch (IOException exception) {
                                    throw new UncheckedIOException(exception);
                                }
                            },
                            indices -> {
                                try {
                                    mailbox.markRead(agentId, indices);
                                } catch (IOException exception) {
                                    throw new UncheckedIOException(exception);
                                }
                            })));
            ConversationManager conversation = createConversation(runtime, definition, request);
            Backend backend = BackendFactory.create(team.backend());
            if (team.backend() != BackendType.IN_PROCESS) {
                mailbox.write(
                        agentId,
                        new Message("lead", request.prompt(), 0, false, "", MessageType.TEXT, "", null));
            }
            SpawnResult spawned = backend.spawn(new SpawnRequest(
                    team.sanitizedName(),
                    memberName,
                    agentId,
                    worktree.path().toString(),
                    runtime.session().sessionDirectory().toString(),
                    definition.isFork() ? "" : definition.name(),
                    model,
                    request.prompt(),
                    planModeRequired,
                    child,
                    conversation,
                    taskManager));
            String effectiveAgentId = spawned.agentId().isBlank() ? agentId : spawned.agentId();
            String contextAgentId = effectiveAgentId;
            child.setToolContext(ToolContext.root()
                    .withCwd(worktree.path())
                    .withTeammate(new TeammateContext(
                            team.sanitizedName(),
                            memberName,
                            contextAgentId,
                            team.backend(),
                            () -> {
                                try {
                                    return mailbox.readUnread(contextAgentId);
                                } catch (IOException exception) {
                                    throw new UncheckedIOException(exception);
                                }
                            },
                            indices -> {
                                try {
                                    mailbox.markRead(contextAgentId, indices);
                                } catch (IOException exception) {
                                    throw new UncheckedIOException(exception);
                                }
                            })));
            registry.register(memberName, effectiveAgentId);
            team.addMember(new TeammateInfo(
                    memberName,
                    effectiveAgentId,
                    definition.isFork() ? "" : definition.name(),
                    model,
                    worktree.path().toString(),
                    worktree.branch(),
                    team.backend(),
                    spawned.paneId(),
                    true,
                    planModeRequired,
                    runtime.session().sessionDirectory().toString()));
            return ToolExecutionResult.ok("""
                    {"memberName":"%s","agentId":"%s","worktree":"%s","backend":"%s","paneId":"%s"}"""
                    .formatted(
                            escape(memberName),
                            escape(effectiveAgentId),
                            escape(worktree.path().toString()),
                            team.backend().wireValue(),
                            escape(spawned.paneId())));
        } catch (Exception exception) {
            try {
                worktreeManager.remove("team-" + team.sanitizedName() + "/" + memberName, new ExitOptions(true));
            } catch (IOException ignored) {
                // 保留原始 spawn 错误；残留 Worktree 供用户检查。
            }
            return ToolExecutionResult.error("启动 Team 队员失败：" + safeMessage(exception));
        }
    }

    static String buildTeamContextReminder(Team team, String memberName, String agentId) {
        return """
                <team-context>
                你是 Team %s 的队员 %s（agentId=%s）。
                只能在本 Team 内使用协作工具并与队友通信；在完成当前任务后应向 Lead 汇报。
                </team-context>""".formatted(team.name(), memberName, agentId);
    }

    public static String teamSystemPromptSuffix() {
        return """
                IMPORTANT: You are running as an agent in a team.
                Just writing a response in text is not visible to others
                on your team - you MUST use the SendMessage tool.
                The user interacts primarily with the team lead.
                Your work is coordinated through the task system
                and teammate messaging.
                """;
    }

    private void restore() throws IOException {
        try (Stream<Path> entries = Files.list(teamsDirectory)) {
            for (Path directory : entries.filter(Files::isDirectory).toList()) {
                Path config = directory.resolve("config.json");
                try {
                    Optional<Team.Snapshot> snapshot = Persistence.readJson(config, Team.Snapshot.class);
                    snapshot.ifPresent(value -> teams.put(value.sanitizedName(), new Team(value, directory)));
                } catch (Exception exception) {
                    System.err.println("team: 跳过无效配置 " + config + "：" + safeMessage(exception));
                }
            }
        }
    }

    private String nextAvailableName(String baseName) {
        String candidate = baseName;
        int suffix = 2;
        while (teams.containsKey(candidate) || Files.exists(teamsDirectory.resolve(candidate))) {
            candidate = baseName + "-" + suffix++;
        }
        return candidate;
    }

    private static String nextMemberName(Team team, String requestedName) {
        if (requestedName != null && !requestedName.isBlank()) {
            String sanitized = Persistence.sanitize(requestedName);
            if (sanitized.isBlank()) {
                throw new IllegalArgumentException("队员名称不包含可用于路径的字符");
            }
            if (team.memberByName(sanitized).isPresent()) {
                throw new MemberExistsException(sanitized);
            }
            return sanitized;
        }
        int number = 1;
        while (team.memberByName("member-" + number).isPresent()) {
            number++;
        }
        return "member-" + number;
    }

    private Definition resolveDefinition(TeamSpawnRequest request) {
        String type = request.subagentType() == null ? "" : request.subagentType().strip();
        if (!type.isBlank()) {
            return catalog.resolve(type).orElse(null);
        }
        if (forkTeammateEnabled) {
            return catalog.forkDefinition();
        }
        return catalog.resolve("general-purpose").orElse(null);
    }

    private static ConversationManager createConversation(
            SessionRuntime runtime,
            Definition definition,
            TeamSpawnRequest request) throws IOException {
        if (!definition.isFork()) {
            return new ConversationManager();
        }
        List<com.mewcode.conversation.Message> forked = Fork.buildForkedMessages(
                request.parentConversation() == null ? List.of() : request.parentConversation().getMessages(),
                request.prompt());
        try (Writer writer = Writer.create(runtime.session().sessionDirectory())) {
            writer.appendAll(forked);
        }
        return ConversationManager.fromMessages(forked, null, null);
    }

    private static String requestedModel(String requested, Definition definition) {
        return requested == null || requested.isBlank() || "inherit".equalsIgnoreCase(requested)
                ? definition.model()
                : requested;
    }

    /**
     * 在队员开始新一轮任务前补齐 Lead 当前工作树的文件。
     *
     * <p>同步失败不阻止任务投递，避免因为文件刷新问题丢失 Lead 已发送的消息。</p>
     */
    public void syncMemberWorktreeBeforeTask(Team team, TeammateInfo member) {
        if (worktreeManager == null
                || team == null
                || member == null
                || "lead".equals(member.name())
                || member.worktreePath().isBlank()) {
            return;
        }
        try {
            TeammateInfo latest = team.reloadMemberByName(member.name()).orElse(null);
            if (latest == null || Boolean.TRUE.equals(latest.isActive())) {
                return;
            }
            syncWorktreeBeforeTask(latest.name(), Path.of(latest.worktreePath()));
        } catch (IOException exception) {
            System.err.println("team: 刷新成员状态失败，跳过 Worktree 同步："
                    + member.name() + "，" + safeMessage(exception));
        }
    }

    private void syncWorktreeBeforeTask(Team team, String memberName) {
        syncWorktreeBeforeTask(
                memberName,
                projectRoot.resolve(".mewcode").resolve("worktrees")
                        .resolve("team-" + team.sanitizedName() + "+" + memberName));
    }

    private void syncWorktreeBeforeTask(String memberName, Path worktreePath) {
        try {
            WorktreeSyncReport report = worktreeManager.syncFromRepository(worktreePath);
            if (report.changedFiles() > 0 || report.skippedModifiedFiles() > 0) {
                System.err.printf(
                        "team: 已同步队员 %s 的 Worktree，新增 %d 个文件，更新 %d 个文件，跳过 %d 个本地修改%n",
                        memberName,
                        report.copiedFiles(),
                        report.updatedFiles(),
                        report.skippedModifiedFiles());
            }
        } catch (IOException exception) {
            System.err.println("team: 同步队员 Worktree 失败，继续投递任务："
                    + memberName + "，" + safeMessage(exception));
        }
    }

    private static String escape(String value) {
        return (value == null ? "" : value).replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private void cleanMemberResources(Team team, TeammateInfo member, List<IOException> failures) {
        try {
            if (member.backendType() == BackendType.IN_PROCESS) {
                taskManager.stop(member.agentId());
            } else {
                BackendFactory.create(member.backendType()).kill(member.paneId(), member.agentId());
            }
        } catch (IOException | IllegalArgumentException exception) {
            if (exception instanceof IOException ioException) {
                failures.add(ioException);
            }
        }
        if (worktreeManager != null) {
            try {
                worktreeManager.remove(
                        "team-" + team.sanitizedName() + "/" + member.name(),
                        new ExitOptions(true));
            } catch (IOException exception) {
                failures.add(exception);
            }
        }
        if (!member.sessionDir().isBlank()) {
            deleteTree(Path.of(member.sessionDir()), failures);
        }
    }

    private static void deleteTree(Path path, List<IOException> failures) {
        if (!Files.exists(path)) {
            return;
        }
        try (Stream<Path> paths = Files.walk(path)) {
            for (Path candidate : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(candidate);
            }
        } catch (IOException exception) {
            failures.add(exception);
        }
    }

    private static String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? "未知错误" : message;
    }
}
