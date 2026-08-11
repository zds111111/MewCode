package com.mewcode.tui;

import com.mewcode.agent.Agent;
import com.mewcode.agent.AgentTool;
import com.mewcode.agent.AgentEvent;
import com.mewcode.agent.ApprovalRequest;
import com.mewcode.agent.CompactEvent;
import com.mewcode.agent.CompletionReason;
import com.mewcode.agent.SessionRuntime;
import com.mewcode.command.Builtins;
import com.mewcode.command.BuiltinTeam;
import com.mewcode.command.CommandRegistry;
import com.mewcode.command.Dispatch;
import com.mewcode.command.Kind;
import com.mewcode.command.Ui;
import com.mewcode.compact.state.SessionContext;
import com.mewcode.hook.DispatchResult;
import com.mewcode.hook.Event;
import com.mewcode.hook.HookEngine;
import com.mewcode.hook.HookRule;
import com.mewcode.hook.Payload;
import com.mewcode.config.ProviderConfig;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.llm.CancellationToken;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.StreamEvent;
import com.mewcode.llm.Usage;
import com.mewcode.memory.Manager;
import com.mewcode.memory.MemoryEntry;
import com.mewcode.memory.MemoryListing;
import com.mewcode.prompt.PromptBuilder;
import com.mewcode.prompt.PromptSession;
import com.mewcode.permission.Mode;
import com.mewcode.permission.Outcome;
import com.mewcode.permission.PermissionEngine;
import com.mewcode.session.SessionInfo;
import com.mewcode.session.SessionList;
import com.mewcode.session.SessionLoader;
import com.mewcode.session.Writer;
import com.mewcode.skill.SkillCatalog;
import com.mewcode.skill.SkillMatchResult;
import com.mewcode.skill.SkillMatcher;
import com.mewcode.tool.InstallSkillTool;
import com.mewcode.tool.Filter;
import com.mewcode.tool.ToolRegistry;
import com.mewcode.tool.ToolContext;
import com.mewcode.worktree.WorktreeManager;
import com.mewcode.team.TeamManager;
import com.mewcode.subagent.Source;
import com.mewcode.tui.tea.AgentEventMessage;
import com.mewcode.tui.tea.Command;
import com.mewcode.tui.tea.Key;
import com.mewcode.tui.tea.KeyPressMessage;
import com.mewcode.tui.tea.LeadMailMessage;
import com.mewcode.tui.tea.Message;
import com.mewcode.tui.tea.Model;
import com.mewcode.tui.tea.SkillMatchMessage;
import com.mewcode.tui.tea.StreamEventMessage;
import com.mewcode.tui.tea.TaskCompletedMessage;
import com.mewcode.tui.tea.Style;
import com.mewcode.tui.tea.TickMessage;
import com.mewcode.tui.tea.UpdateResult;
import com.mewcode.tui.tea.WindowSizeMessage;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.atomic.AtomicBoolean;
import com.mewcode.task.BackgroundTask;

public final class MewCodeModel implements Model, Ui {
    private final List<ProviderConfig> providers;
    private final ToolRegistry registry;
    private final PermissionEngine permissionEngine;
    private final SessionRuntime runtime;
    private final HookEngine hookEngine;
    private final CommandRegistry commandRegistry;
    private final SkillCatalog skillCatalog;
    private final SkillMatcher skillMatcher = new SkillMatcher();
    private final Set<String> registeredSkillCommands = new LinkedHashSet<>();
    private final CompletionMenu completionMenu = new CompletionMenu();
    private final List<Command> pendingCommands = new ArrayList<>();
    private final CancellationToken applicationCancellation = new CancellationToken();
    private ConversationManager conversation;
    private final PromptSession promptSession;
    private Writer writer;
    private final Manager memoryManager;
    private final Path workspace;
    private final List<ChatMessage> transcript = new ArrayList<>();
    private final StringBuilder input = new StringBuilder();
    private int inputCursorIndex;
    private final StringBuilder streamBuffer = new StringBuilder();
    private AppState state;
    private ProviderConfig activeProvider;
    private LlmClient client;
    private Agent agent;
    private int selectedProvider;
    private int width = 80;
    private int height = 24;
    private int spinnerFrame;
    private Instant requestStartedAt;
    private int committedUpTo;
    private int inputCursorRow = -1;
    private int inputCursorColumn;
    private int viewportAnchorRow = -1;
    private Mode mode;
    private CancellationToken turnCancellation;
    private int currentIteration;
    private Usage totalUsage = new Usage(0, 0);
    private final List<ToolDisplay> currentTools = new ArrayList<>();
    private ApprovalRequest pendingApproval;
    private int approvalCursor;
    private List<SessionInfo> resumeSessions = List.of();
    private String resumeQuery = "";
    private int resumeCursor;
    private MemoryListing memoryListing = MemoryListing.empty();
    private int memoryCursor;
    private MemoryEntry selectedMemory;
    private AppState memoryDeleteReturnState;
    private String memoryMessage = "";
    private boolean sessionEnded;
    private volatile com.mewcode.task.Manager taskManager;
    private TeamManager teamManager;
    private WorktreeManager worktreeManager;
    private Path activeCwd;
    private String commandArguments = "";
    private List<String> leadAllowedTools;
    private String leadSystemPromptSuffix = "";
    private boolean coordinatorMode;

    public MewCodeModel(List<ProviderConfig> providers) {
        this(
                providers,
                ToolRegistry.createDefault(),
                PermissionEngine.create(java.nio.file.Path.of("")),
                SessionRuntime.createDefault(),
                null,
                null,
                "",
                "",
                Path.of(""),
                null);
    }

    public MewCodeModel(List<ProviderConfig> providers, ToolRegistry registry) {
        this(
                providers,
                registry,
                PermissionEngine.create(java.nio.file.Path.of("")),
                SessionRuntime.createDefault(),
                null,
                null,
                "",
                "",
                Path.of(""),
                null);
    }

    public MewCodeModel(
            List<ProviderConfig> providers,
            ToolRegistry registry,
            PermissionEngine permissionEngine) {
        this(
                providers,
                registry,
                permissionEngine,
                SessionRuntime.createDefault(),
                null,
                null,
                "",
                "",
                Path.of(""),
                null);
    }

    public MewCodeModel(
            List<ProviderConfig> providers,
            ToolRegistry registry,
            PermissionEngine permissionEngine,
            SessionRuntime runtime) {
        this(providers, registry, permissionEngine, runtime, null, null, "", "", Path.of(""), null);
    }

    public MewCodeModel(
            List<ProviderConfig> providers,
            ToolRegistry registry,
            PermissionEngine permissionEngine,
            SessionRuntime runtime,
            Writer writer,
            Manager memoryManager,
            String instructionText,
            String memoryText,
            Path workspace) {
        this(
                providers,
                registry,
                permissionEngine,
                runtime,
                writer,
                memoryManager,
                instructionText,
                memoryText,
                workspace,
                null);
    }

    public MewCodeModel(
            List<ProviderConfig> providers,
            ToolRegistry registry,
            PermissionEngine permissionEngine,
            SessionRuntime runtime,
            Writer writer,
            Manager memoryManager,
            String instructionText,
            String memoryText,
            Path workspace,
            HookEngine hookEngine) {
        this.providers = List.copyOf(providers);
        this.registry = registry;
        this.permissionEngine = permissionEngine;
        this.runtime = runtime;
        this.hookEngine = hookEngine;
        runtime.setHookEngine(hookEngine);
        commandRegistry = new CommandRegistry();
        Builtins.registerAll(commandRegistry);
        this.writer = writer;
        this.memoryManager = memoryManager;
        this.workspace = workspace.toAbsolutePath().normalize();
        skillCatalog = new SkillCatalog();
        skillCatalog.loadCatalog(this.workspace);
        if (registry.get("InstallSkill").isEmpty()) {
            registry.register(new InstallSkillTool(skillCatalog, this.workspace, this::reloadSkills));
        }
        conversation = writer == null
                ? new ConversationManager()
                : new ConversationManager(writer::onAppend, writer::onReplace);
        promptSession = new PromptSession();
        promptSession.setCustomInstructions(instructionText);
        promptSession.setLongTermMemory(memoryText);
        if (memoryManager != null) {
            memoryManager.setIndexUpdatedListener(promptSession::setLongTermMemory);
        }
        this.mode = permissionEngine.startMode();
        if (providers.size() == 1) {
            activate(0);
            state = AppState.CHAT;
        } else {
            state = AppState.PROVIDER_SELECT;
        }
    }

    @Override
    public Command init() {
        dispatchSessionStart();
        Command startup = Command.println(
                Styles.EMPHASIS + PromptBuilder.banner() + Style.RESET
                        + Styles.MUTED + "Ready. 输入 /help 查看可用命令。" + Style.RESET);
        if (taskManager != null) {
            return Command.batch(
                    startup,
                    Command.checkWindowSize(),
                    Command.run(this::startTaskConsumers));
        }
        return Command.batch(startup, Command.checkWindowSize());
    }

    /** 启动入口在运行 Program 前注入后台任务管理器。 */
    public void setTaskManager(com.mewcode.task.Manager taskManager) {
        this.taskManager = taskManager;
    }

    /** 注入 Team 管理器后注册 `/team` 本地命令。 */
    public void setTeamManager(TeamManager teamManager) {
        this.teamManager = teamManager;
        BuiltinTeam.register(commandRegistry, teamManager);
    }

    /** 在启动期配置主 Agent 的工具边界与系统提示。 */
    public void configureLeadAgent(List<String> allowedTools, String systemPromptSuffix, boolean coordinatorMode) {
        leadAllowedTools = allowedTools == null ? null : List.copyOf(allowedTools);
        leadSystemPromptSuffix = systemPromptSuffix == null ? "" : systemPromptSuffix;
        this.coordinatorMode = coordinatorMode;
        if (agent != null) {
            agent.setAllowedTools(leadAllowedTools);
            agent.appendSystemPrompt(leadSystemPromptSuffix);
        }
    }

    @Override
    public UpdateResult update(Message message) {
        if (message instanceof WindowSizeMessage size) {
            width = Math.max(20, size.width());
            height = Math.max(10, size.height());
            return UpdateResult.unchanged(this);
        }
        if (message instanceof TickMessage) {
            if (state != AppState.SKILL_MATCHING
                    && state != AppState.STREAMING
                    && state != AppState.APPROVING) {
                return UpdateResult.unchanged(this);
            }
            spinnerFrame++;
            return new UpdateResult(this, Command.tick(Duration.ofMillis(250)));
        }
        if (message instanceof SkillMatchMessage matched) {
            return handleSkillMatch(matched);
        }
        if (message instanceof KeyPressMessage keyPress) {
            return handleKey(keyPress);
        }
        if (message instanceof StreamEventMessage streamEvent) {
            return handleStreamEvent(streamEvent.event());
        }
        if (message instanceof AgentEventMessage agentEvent) {
            return handleAgentEvent(agentEvent.event());
        }
        if (message instanceof TaskCompletedMessage completed) {
            return handleTaskCompleted(completed.taskId());
        }
        if (message instanceof LeadMailMessage leadMail) {
            return handleLeadMail(leadMail);
        }
        return UpdateResult.unchanged(this);
    }

    @Override
    public String view() {
        StringBuilder view = new StringBuilder();
        inputCursorRow = -1;
        inputCursorColumn = 0;
        viewportAnchorRow = -1;
        if (state == AppState.PROVIDER_SELECT) {
            view.append(Styles.EMPHASIS).append("Choose provider").append(Style.RESET).append('\n');
            int visibleCount = Math.max(1, height - 2);
            int firstVisible = windowStart(providers.size(), selectedProvider, visibleCount);
            int lastVisible = Math.min(providers.size(), firstVisible + visibleCount);
            for (int index = firstVisible; index < lastVisible; index++) {
                ProviderConfig provider = providers.get(index);
                String marker = index == selectedProvider ? Styles.ASSISTANT + "❯" + Style.RESET : " ";
                if (index == selectedProvider) {
                    viewportAnchorRow = renderedLineCount(view);
                }
                view.append(marker).append(" ").append(provider.name())
                        .append(Styles.MUTED).append("  ").append(provider.model()).append(Style.RESET)
                        .append('\n');
            }
            view.append(Styles.MUTED).append("Use ↑/↓ then Enter").append(Style.RESET);
            return view.toString();
        }

        if (state == AppState.RESUMING) {
            return resumeView();
        }
        if (state == AppState.MEMORY_LIST) {
            return memoryListView();
        }
        if (state == AppState.MEMORY_DETAIL) {
            return memoryDetailView();
        }
        if (state == AppState.MEMORY_DELETE_CONFIRM) {
            return memoryDeleteConfirmView();
        }

        if (state == AppState.SKILL_MATCHING || state == AppState.STREAMING || state == AppState.APPROVING) {
            if (streamBuffer.isEmpty()) {
                viewportAnchorRow = renderedLineCount(view);
                view.append(runningStatus()).append('\n');
            } else {
                view.append(Styles.ASSISTANT).append("MewCode").append(Style.RESET).append('\n');
                int streamRows = Math.max(1, height - 10);
                view.append(visibleTail(streamBuffer.toString(), streamRows, Math.max(10, width - 1)))
                        .append('\n');
                viewportAnchorRow = renderedLineCount(view);
                view.append(runningStatus()).append('\n');
            }
        }

        if (state == AppState.APPROVING && pendingApproval != null) {
            viewportAnchorRow = renderedLineCount(view) + 5;
            view.append('\n').append(approvalBlock(pendingApproval, approvalCursor)).append('\n');
        }

        if (!view.isEmpty()) {
            view.append('\n');
        }
        int separatorWidth = Math.max(1, Math.min(40, width - 1));
        view.append(Styles.MUTED).append("─".repeat(separatorWidth)).append(Style.RESET)
                .append('\n');
        view.append("┌─ ").append(input.isEmpty() ? Styles.MUTED + "Send a message..." + Style.RESET : "")
                .append('\n');
        if (!input.isEmpty()) {
            String[] lines = input.toString().split("\\R", -1);
            int lineStart = 0;
            for (int index = 0; index < lines.length; index++) {
                String line = lines[index];
                int row = renderedLineCount(view);
                view.append("│ ❯ ").append(line).append('\n');
                int lineEnd = lineStart + line.length();
                if (inputCursorIndex >= lineStart && inputCursorIndex <= lineEnd) {
                    inputCursorRow = row;
                    inputCursorColumn = 4 + displayWidth(input.substring(lineStart, inputCursorIndex));
                }
                lineStart = lineEnd + 1;
            }
        } else {
            inputCursorRow = renderedLineCount(view);
            inputCursorColumn = 4;
            view.append("│ ❯ ").append('\n');
        }
        view.append("└─").append('\n');
        if (completionMenu.active()) {
            view.append(completionMenu.render(width));
        }
        String modeName = mode.statusLabel() + (coordinatorMode ? " [COORDINATOR]" : "");
        String modelName = activeProvider.model() + "  " + usageSummary(totalUsage);
        int statusSpacing = 2;
        view.append(Styles.MUTED).append(modeName).append(Style.RESET)
                .append(" ".repeat(statusSpacing))
                .append(Styles.MUTED).append(modelName).append(Style.RESET);
        return view.toString();
    }

    @Override
    public int cursorRow() {
        return inputCursorRow;
    }

    @Override
    public int cursorColumn() {
        return inputCursorColumn;
    }

    @Override
    public int viewportAnchorRow() {
        return viewportAnchorRow;
    }

    @Override
    public boolean hideCursor() {
        return state == AppState.SKILL_MATCHING || state == AppState.STREAMING || state == AppState.APPROVING;
    }

    @Override
    public String dumpHistory() {
        StringBuilder history = new StringBuilder();
        for (int index = committedUpTo; index < transcript.size(); index++) {
            ChatMessage message = transcript.get(index);
            history.append(renderMessage(message)).append("\n\n");
        }
        return history.toString().stripTrailing();
    }

    private Command commitMessage(ChatMessage message) {
        transcript.add(message);
        committedUpTo = transcript.size();
        return Command.println(renderMessage(message));
    }

    private Command commitMessages(List<ChatMessage> messages) {
        if (messages.isEmpty()) {
            return Command.none();
        }
        Command[] commands = new Command[messages.size()];
        for (int index = 0; index < messages.size(); index++) {
            ChatMessage message = messages.get(index);
            transcript.add(message);
            commands[index] = Command.println(renderMessage(message));
        }
        committedUpTo = transcript.size();
        return commands.length == 1 ? commands[0] : Command.batch(commands);
    }

    private Command commitPendingTranscript() {
        if (committedUpTo >= transcript.size()) {
            return Command.none();
        }
        Command[] commands = new Command[transcript.size() - committedUpTo];
        for (int index = committedUpTo; index < transcript.size(); index++) {
            commands[index - committedUpTo] = Command.println(renderMessage(transcript.get(index)));
        }
        committedUpTo = transcript.size();
        return commands.length == 1 ? commands[0] : Command.batch(commands);
    }

    private UpdateResult handleKey(KeyPressMessage keyPress) {
        if (keyPress.key() == Key.EOF) {
            shutdown();
            return new UpdateResult(this, Command.quit());
        }
        if (keyPress.key() == Key.CTRL_C) {
            if (isTaskActive()) {
                cancelCurrentTurn();
                return UpdateResult.unchanged(this);
            }
            shutdown();
            return new UpdateResult(this, Command.quit());
        }
        if (keyPress.key() == Key.ESC) {
            if (isTaskActive()
                    && input.toString().startsWith("/")) {
                input.setLength(0);
                inputCursorIndex = 0;
                completionMenu.hide();
                return UpdateResult.unchanged(this);
            }
            if (state == AppState.CHAT && completionMenu.active()) {
                completionMenu.hide();
                return UpdateResult.unchanged(this);
            }
            if (state == AppState.RESUMING) {
                cancelResume();
                return UpdateResult.unchanged(this);
            }
            if (state == AppState.MEMORY_LIST) {
                cancelMemoryManagement();
                return UpdateResult.unchanged(this);
            }
            if (state == AppState.MEMORY_DETAIL) {
                state = AppState.MEMORY_LIST;
                return UpdateResult.unchanged(this);
            }
            if (state == AppState.MEMORY_DELETE_CONFIRM) {
                state = memoryDeleteReturnState;
                return UpdateResult.unchanged(this);
            }
            if (isTaskActive()) {
                cancelCurrentTurn();
            }
            return UpdateResult.unchanged(this);
        }
        if (state == AppState.PROVIDER_SELECT) {
            return handleProviderSelection(keyPress);
        }
        UpdateResult busyLocalCommand = handleBusyLocalCommand(keyPress);
        if (busyLocalCommand != null) {
            return busyLocalCommand;
        }
        if (state == AppState.APPROVING) {
            return updateApproving(keyPress);
        }
        if (state == AppState.RESUMING) {
            return updateResuming(keyPress);
        }
        if (state == AppState.MEMORY_LIST) {
            return updateMemoryList(keyPress);
        }
        if (state == AppState.MEMORY_DETAIL) {
            return updateMemoryDetail(keyPress);
        }
        if (state == AppState.MEMORY_DELETE_CONFIRM) {
            return updateMemoryDeleteConfirm(keyPress);
        }
        if (state == AppState.SKILL_MATCHING || state == AppState.STREAMING) {
            if (keyPress.key() == Key.TEXT && "/".equals(keyPress.text())) {
                return new UpdateResult(
                        this,
                        Command.println(Styles.MUTED + "请等待当前任务完成。" + Style.RESET));
            }
            return UpdateResult.unchanged(this);
        }

        UpdateResult completionResult = handleCompletionKey(keyPress);
        if (completionResult != null) {
            return completionResult;
        }

        return switch (keyPress.key()) {
            case REVERSE_TAB -> {
                setMode(nextMode(mode));
                yield new UpdateResult(this, Command.println(
                        Styles.MUTED + "权限模式已切换为 " + mode.statusLabel() + Style.RESET));
            }
            case TEXT -> {
                input.insert(inputCursorIndex, keyPress.text());
                inputCursorIndex += keyPress.text().length();
                syncCompletionFromInput();
                yield UpdateResult.unchanged(this);
            }
            case BACKSPACE -> {
                if (inputCursorIndex > 0) {
                    int previousIndex = Character.offsetByCodePoints(input, inputCursorIndex, -1);
                    input.delete(previousIndex, inputCursorIndex);
                    inputCursorIndex = previousIndex;
                }
                syncCompletionFromInput();
                yield UpdateResult.unchanged(this);
            }
            case ALT_ENTER -> {
                input.insert(inputCursorIndex, '\n');
                inputCursorIndex++;
                syncCompletionFromInput();
                yield UpdateResult.unchanged(this);
            }
            case LEFT -> {
                if (inputCursorIndex > 0) {
                    inputCursorIndex = Character.offsetByCodePoints(input, inputCursorIndex, -1);
                }
                yield UpdateResult.unchanged(this);
            }
            case RIGHT -> {
                if (inputCursorIndex < input.length()) {
                    inputCursorIndex = Character.offsetByCodePoints(input, inputCursorIndex, 1);
                }
                yield UpdateResult.unchanged(this);
            }
            case ENTER -> submitInput();
            default -> UpdateResult.unchanged(this);
        };
    }

    private UpdateResult handleBusyLocalCommand(KeyPressMessage keyPress) {
        if (!isTaskActive()) {
            return null;
        }
        boolean capturingSlash = input.toString().startsWith("/");
        if (!capturingSlash && !(keyPress.key() == Key.TEXT && "/".equals(keyPress.text()))) {
            return null;
        }
        if (capturingSlash) {
            UpdateResult completionResult = handleCompletionKey(keyPress);
            if (completionResult != null) {
                return completionResult;
            }
        }
        return switch (keyPress.key()) {
            case TEXT -> {
                input.insert(inputCursorIndex, keyPress.text());
                inputCursorIndex += keyPress.text().length();
                syncCompletionFromInput();
                yield UpdateResult.unchanged(this);
            }
            case BACKSPACE -> {
                if (inputCursorIndex > 0) {
                    int previousIndex = Character.offsetByCodePoints(input, inputCursorIndex, -1);
                    input.delete(previousIndex, inputCursorIndex);
                    inputCursorIndex = previousIndex;
                }
                syncCompletionFromInput();
                yield UpdateResult.unchanged(this);
            }
            case ENTER -> submitBusySlashInput();
            default -> UpdateResult.unchanged(this);
        };
    }

    private UpdateResult submitBusySlashInput() {
        String text = input.toString().strip();
        input.setLength(0);
        inputCursorIndex = 0;
        completionMenu.hide();
        Dispatch.Parsed parsed = Dispatch.parse(text);
        if (!parsed.slashInput()) {
            return new UpdateResult(
                    this,
                    Command.println(Styles.MUTED + "请等待当前任务完成。" + Style.RESET));
        }
        com.mewcode.command.Command command = commandRegistry.lookup(parsed.name()).orElse(null);
        if (command == null || (command.kind() != Kind.LOCAL && !"exit".equals(command.name()))) {
            return new UpdateResult(
                    this,
                    Command.println(Styles.MUTED + "请等待当前任务完成。" + Style.RESET));
        }
        return dispatchSlash(text);
    }

    private UpdateResult handleCompletionKey(KeyPressMessage keyPress) {
        if (!completionMenu.active()) {
            return null;
        }
        return switch (keyPress.key()) {
            case UP -> {
                completionMenu.moveUp();
                yield UpdateResult.unchanged(this);
            }
            case DOWN -> {
                completionMenu.moveDown();
                yield UpdateResult.unchanged(this);
            }
            case TAB, ENTER -> {
                com.mewcode.command.Command selected = completionMenu.selected();
                completionMenu.hide();
                if (selected == null) {
                    if (keyPress.key() == Key.ENTER) {
                        yield submitInput();
                    }
                    yield UpdateResult.unchanged(this);
                }
                input.setLength(0);
                inputCursorIndex = 0;
                yield dispatchSlash("/" + selected.name());
            }
            case ESC -> {
                completionMenu.hide();
                yield UpdateResult.unchanged(this);
            }
            default -> null;
        };
    }

    private void syncCompletionFromInput() {
        completionMenu.update(input.toString(), commandRegistry);
    }

    private UpdateResult handleProviderSelection(KeyPressMessage keyPress) {
        switch (keyPress.key()) {
            case UP -> selectedProvider = Math.floorMod(selectedProvider - 1, providers.size());
            case DOWN -> selectedProvider = Math.floorMod(selectedProvider + 1, providers.size());
            case ENTER -> {
                activate(selectedProvider);
                state = AppState.CHAT;
            }
            default -> {
            }
        }
        return UpdateResult.unchanged(this);
    }

    private UpdateResult submitInput() {
        String text = input.toString().strip();
        if (text.isEmpty()) {
            return UpdateResult.unchanged(this);
        }
        Dispatch.Parsed parsed = Dispatch.parse(text);
        if (!parsed.slashInput()) {
            DispatchResult result = dispatchHook(Event.USER_PROMPT_SUBMIT, Map.of("prompt", text));
            if (result.blocked()) {
                String reason = "[hook %s] %s".formatted(result.blockingHookName(), result.reason());
                return new UpdateResult(this, Command.println(Styles.ERROR + reason + Style.RESET));
            }
        }
        input.setLength(0);
        inputCursorIndex = 0;
        completionMenu.hide();
        return parsed.slashInput() ? dispatchSlash(text) : startTurn(text, true);
    }

    private UpdateResult dispatchSlash(String text) {
        Dispatch.Parsed parsed = Dispatch.parse(text);
        if (!parsed.slashInput()) {
            return startTurn(text, true);
        }
        com.mewcode.command.Command command = commandRegistry.lookup(parsed.name()).orElse(null);
        if (command == null) {
            return new UpdateResult(
                    this,
                    Command.println(Styles.MUTED
                            + "未知命令: " + text + "。输入 /help 查看可用命令。" + Style.RESET));
        }
        if (command.description().endsWith("[skill]")) {
            return startSkillTurn(command.name(), parsed.arguments());
        }
        if (!parsed.arguments().isBlank()
                && !"worktree".equals(command.name())
                && !"team".equals(command.name())) {
            return new UpdateResult(
                    this,
                    Command.println(Styles.MUTED
                            + "未知命令: " + text + "。输入 /help 查看可用命令。" + Style.RESET));
        }
        if (command.kind() != Kind.LOCAL
                && !"exit".equals(command.name())
                && state != AppState.CHAT) {
            return new UpdateResult(
                    this,
                    Command.println(Styles.MUTED + "请等待当前任务完成。" + Style.RESET));
        }
        pendingCommands.clear();
        try {
            commandArguments = parsed.arguments();
            command.handler().handle(this);
        } catch (Exception exception) {
            error(safeMessage(exception));
        } finally {
            commandArguments = "";
        }
        return drainPendingCommands();
    }

    private UpdateResult drainPendingCommands() {
        if (pendingCommands.isEmpty()) {
            return UpdateResult.unchanged(this);
        }
        Command[] commands = pendingCommands.toArray(Command[]::new);
        pendingCommands.clear();
        return new UpdateResult(this, Command.batch(commands));
    }

    private UpdateResult startManualCompact() {
        return new UpdateResult(this, Command.run(program -> Thread.ofVirtual()
                .name("mewcode-manual-compact")
                .start(() -> {
                    Agent.ForceCompactResult result = agent.runForceCompact(conversation, mode);
                    String notice = result.error() == null
                            ? "已压缩 token 从 %d 降至 %d".formatted(
                                    result.beforeTokens(), result.afterTokens())
                            : "压缩失败: " + result.error().getMessage();
                    program.send(new AgentEventMessage(new AgentEvent.Notice(notice)));
                })));
    }

    @Override
    public void println(String text) {
        pendingCommands.add(Command.println(Styles.MUTED + text + Style.RESET));
    }

    @Override
    public String commandArguments() {
        return commandArguments;
    }

    @Override
    public com.mewcode.command.WorktreeAccessor worktreeAccessor() {
        return worktreeManager == null ? null : new TuiWorktreeAccessor(worktreeManager, this::setActiveCwd);
    }

    /** 在运行 Program 前注入 Worktree 管理器。 */
    public void setWorktreeManager(WorktreeManager manager) {
        worktreeManager = manager;
        if (manager != null && manager.currentSession() != null) {
            activeCwd = Path.of(manager.currentSession().worktreePath()).toAbsolutePath().normalize();
        }
    }

    @Override
    public void error(String text) {
        pendingCommands.add(Command.println(Styles.ERROR + text + Style.RESET));
    }

    @Override
    public Mode mode() {
        return mode;
    }

    @Override
    public void setMode(Mode nextMode) {
        mode = nextMode;
        if (nextMode == Mode.PLAN) {
            promptSession.enterPlanMode();
        } else {
            promptSession.exitPlanMode();
        }
    }

    @Override
    public void sendPreset(String displayLabel, String userMessage) {
        pendingCommands.add(startTurn(userMessage, false).command());
    }

    @Override
    public void quit() {
        dispatchSessionEnd();
        shutdown();
        pendingCommands.add(Command.quit());
    }

    @Override
    public void forceCompact() {
        if (agent == null) {
            error("Agent 尚未就绪。");
            return;
        }
        pendingCommands.add(startManualCompact().command());
    }

    @Override
    public void openResumeMenu() {
        pendingCommands.add(beginResume().command());
    }

    @Override
    public void clearAndNewSession() {
        try {
            dispatchSessionEnd();
            if (writer != null) {
                writer.close();
            }
            SessionContext nextSession = SessionContext.create(workspace);
            Writer nextWriter = Writer.create(nextSession.sessionDirectory());
            if (activeProvider != null) {
                nextWriter.setModel(activeProvider.model());
            }
            writer = nextWriter;
            conversation = new ConversationManager(writer::onAppend, writer::onReplace);
            runtime.resetForNewSession(nextSession);
            dispatchSessionStart();
            transcript.clear();
            committedUpTo = 0;
            streamBuffer.setLength(0);
            input.setLength(0);
            inputCursorIndex = 0;
            currentTools.clear();
            currentIteration = 0;
            totalUsage = new Usage(0, 0);
            println("已结束当前会话并开启新会话。");
        } catch (IOException exception) {
            error("创建新会话失败：" + safeMessage(exception));
        }
    }

    @Override
    public long inputTokens() {
        return totalUsage.inputTokens();
    }

    @Override
    public long outputTokens() {
        return totalUsage.outputTokens();
    }

    @Override
    public int toolCount() {
        return registry.count();
    }

    @Override
    public int memoryCount() {
        return memoryFileNames().size();
    }

    @Override
    public List<String> memoryFileNames() {
        return memoryManager == null ? List.of() : memoryManager.loadedFileNames();
    }

    @Override
    public String modelName() {
        return activeProvider == null ? "" : activeProvider.model();
    }

    @Override
    public String workingDirectory() {
        return workspace.toString();
    }

    @Override
    public String sessionId() {
        return runtime.session().sessionId();
    }

    @Override
    public String sessionPath() {
        return runtime.session().sessionDirectory().resolve("conversation.jsonl").toString();
    }

    @Override
    public List<String> skillNames() {
        return skillCatalog.list().stream().map(SkillCatalog.SkillMeta::name).toList();
    }

    @Override
    public List<HookRule> hookRules() {
        return hookEngine == null ? List.of() : hookEngine.rules();
    }

    @Override
    public List<String> hookSources() {
        return hookEngine == null ? List.of() : hookEngine.sources();
    }

    private synchronized void wireSkillsToAgent() {
        commandRegistry.unregisterIf(command -> registeredSkillCommands.contains(command.name()));
        registeredSkillCommands.clear();
        for (SkillCatalog.SkillMeta skill : skillCatalog.list()) {
            registerSkillCommand(skill);
        }
    }

    private synchronized void reloadSkills() {
        skillCatalog.reload(workspace);
        wireSkillsToAgent();
    }

    private void registerSkillCommand(SkillCatalog.SkillMeta skill) {
        if (commandRegistry.contains(skill.name())) {
            return;
        }
        String description = skill.description().isBlank() ? "Skill" : skill.description();
        commandRegistry.register(new com.mewcode.command.Command(
                skill.name(),
                List.of(),
                description + " [skill]",
                Kind.PROMPT,
                false,
                ui -> {
                    // Skill 命令由 TUI 的 PROMPT 分支统一分发。
                }));
        registeredSkillCommands.add(skill.name());
    }

    private UpdateResult beginResume() {
        if (state != AppState.CHAT) {
            return new UpdateResult(this, Command.println(Styles.MUTED + "请等待当前任务完成。" + Style.RESET));
        }
        try {
            resumeSessions = SessionList.list(sessionsDirectory());
            resumeQuery = "";
            resumeCursor = 0;
            state = AppState.RESUMING;
            return UpdateResult.unchanged(this);
        } catch (IOException exception) {
            return new UpdateResult(
                    this,
                    Command.println(Styles.ERROR + "读取会话列表失败：" + safeMessage(exception) + Style.RESET));
        }
    }

    private UpdateResult updateResuming(KeyPressMessage keyPress) {
        List<SessionInfo> filtered = filteredSessions();
        switch (keyPress.key()) {
            case TEXT -> {
                resumeQuery += keyPress.text();
                resumeCursor = 0;
            }
            case BACKSPACE -> {
                if (!resumeQuery.isEmpty()) {
                    resumeQuery = resumeQuery.substring(0, resumeQuery.length() - 1);
                    resumeCursor = 0;
                }
            }
            case UP -> {
                if (!filtered.isEmpty()) {
                    resumeCursor = Math.floorMod(resumeCursor - 1, filtered.size());
                }
            }
            case DOWN -> {
                if (!filtered.isEmpty()) {
                    resumeCursor = Math.floorMod(resumeCursor + 1, filtered.size());
                }
            }
            case ENTER -> {
                if (!filtered.isEmpty()) {
                    return resume(filtered.get(Math.floorMod(resumeCursor, filtered.size())));
                }
            }
            default -> {
            }
        }
        return UpdateResult.unchanged(this);
    }

    private UpdateResult beginMemoryManagement() {
        memoryCursor = 0;
        selectedMemory = null;
        memoryMessage = "";
        refreshMemoryListing();
        state = AppState.MEMORY_LIST;
        return UpdateResult.unchanged(this);
    }

    private UpdateResult updateMemoryList(KeyPressMessage keyPress) {
        List<MemoryEntry> entries = memoryListing.entries();
        switch (keyPress.key()) {
            case UP -> {
                if (!entries.isEmpty()) {
                    memoryCursor = Math.floorMod(memoryCursor - 1, entries.size());
                }
            }
            case DOWN -> {
                if (!entries.isEmpty()) {
                    memoryCursor = Math.floorMod(memoryCursor + 1, entries.size());
                }
            }
            case ENTER -> {
                MemoryEntry entry = currentMemoryEntry();
                if (entry != null) {
                    selectedMemory = entry;
                    state = AppState.MEMORY_DETAIL;
                }
            }
            case TEXT -> {
                if ("d".equalsIgnoreCase(keyPress.text())) {
                    beginMemoryDeleteConfirm(AppState.MEMORY_LIST);
                }
            }
            default -> {
            }
        }
        return UpdateResult.unchanged(this);
    }

    private UpdateResult updateMemoryDetail(KeyPressMessage keyPress) {
        if (keyPress.key() == Key.TEXT && "d".equalsIgnoreCase(keyPress.text())) {
            beginMemoryDeleteConfirm(AppState.MEMORY_DETAIL);
        }
        return UpdateResult.unchanged(this);
    }

    private UpdateResult updateMemoryDeleteConfirm(KeyPressMessage keyPress) {
        if (keyPress.key() == Key.ENTER) {
            deleteSelectedMemory();
        }
        return UpdateResult.unchanged(this);
    }

    private void beginMemoryDeleteConfirm(AppState returnState) {
        MemoryEntry entry = returnState == AppState.MEMORY_LIST ? currentMemoryEntry() : selectedMemory;
        if (entry == null) {
            return;
        }
        selectedMemory = entry;
        memoryDeleteReturnState = returnState;
        state = AppState.MEMORY_DELETE_CONFIRM;
    }

    private void deleteSelectedMemory() {
        int previousCursor = memoryCursor;
        boolean deleted = memoryManager != null && memoryManager.deleteNote(selectedMemory);
        refreshMemoryListing();
        memoryCursor = clampMemoryCursor(previousCursor);
        selectedMemory = null;
        memoryMessage = deleted ? "记忆已删除。" : "记忆不存在或删除失败。";
        state = AppState.MEMORY_LIST;
    }

    private void refreshMemoryListing() {
        if (memoryManager == null) {
            memoryListing = MemoryListing.empty();
            memoryMessage = "记忆管理暂不可用。";
        } else {
            memoryListing = memoryManager.listNotes();
        }
        memoryCursor = clampMemoryCursor(memoryCursor);
    }

    private int clampMemoryCursor(int cursor) {
        int size = memoryListing.entries().size();
        return size == 0 ? 0 : Math.min(Math.max(0, cursor), size - 1);
    }

    private MemoryEntry currentMemoryEntry() {
        List<MemoryEntry> entries = memoryListing.entries();
        return entries.isEmpty() ? null : entries.get(Math.floorMod(memoryCursor, entries.size()));
    }

    private void cancelMemoryManagement() {
        selectedMemory = null;
        memoryDeleteReturnState = null;
        memoryMessage = "";
        state = AppState.CHAT;
    }

    private UpdateResult resume(SessionInfo selected) {
        try {
            SessionLoader.LoadedSession loaded = SessionLoader.loadSession(selected.directory());
            List<com.mewcode.conversation.Message> restored = loaded.messages();
            boolean compacted = false;
            int threshold = runtime.contextWindow()
                    - com.mewcode.compact.CompactConstants.SUMMARY_RESERVE
                    - com.mewcode.compact.CompactConstants.AUTO_SAFETY_MARGIN;
            if (agent != null && threshold > 0 && com.mewcode.compact.Token.estimateMessages(restored) >= threshold) {
                ConversationManager temporary = ConversationManager.fromMessages(restored, null, null);
                Agent.ForceCompactResult result = agent.runForceCompact(temporary, mode);
                if (result.error() == null) {
                    restored = temporary.getMessages();
                    compacted = true;
                }
            }

            dispatchSessionEnd();
            Writer nextWriter = Writer.open(selected.directory());
            nextWriter.setModel(activeProvider.model());
            if (writer != null) {
                writer.close();
            }
            writer = nextWriter;
            runtime.resetForNewSession(com.mewcode.compact.state.SessionContext.open(workspace, selected.id()));
            conversation = ConversationManager.fromMessages(restored, writer::onAppend, writer::onReplace);
            if (compacted) {
                writer.onReplace(restored);
            }
            appendPauseReminder(loaded.lastTimestamp());
            rebuildTranscript(conversation.getMessages());
            String notice = "已恢复会话 %s，共 %d 条消息".formatted(selected.id(), restored.size());
            ChatMessage message = new ChatMessage(ChatMessage.Kind.ASSISTANT, notice, 0);
            Command restoredHistory = commitPendingTranscript();
            Command restoredNotice = commitMessage(message);
            state = AppState.CHAT;
            dispatchSessionResume();
            return new UpdateResult(this, Command.batch(restoredHistory, restoredNotice));
        } catch (IOException exception) {
            state = AppState.CHAT;
            return new UpdateResult(
                    this,
                    Command.println(Styles.ERROR + "恢复会话失败：" + safeMessage(exception) + Style.RESET));
        }
    }

    private void appendPauseReminder(long lastTimestamp) {
        if (lastTimestamp <= 0) {
            return;
        }
        Duration paused = Duration.between(Instant.ofEpochSecond(lastTimestamp), Instant.now());
        if (paused.compareTo(Duration.ofHours(6)) <= 0) {
            return;
        }
        String duration = paused.toDaysPart() > 0
                ? "%d 天 %d 小时".formatted(paused.toDays(), paused.toHoursPart())
                : "%d 小时".formatted(paused.toHours());
        conversation.addUserMessage(
                "[系统提示] 本会话已暂停 %s。部分上下文可能已过时，如需最新信息请重新读取相关文件。".formatted(duration));
    }

    private void rebuildTranscript(List<com.mewcode.conversation.Message> messages) {
        transcript.clear();
        for (com.mewcode.conversation.Message message : messages) {
            switch (message.role()) {
                case USER -> transcript.add(new ChatMessage(ChatMessage.Kind.USER, message.content(), 0));
                case ASSISTANT -> {
                    if (!message.content().isBlank()) {
                        transcript.add(new ChatMessage(ChatMessage.Kind.ASSISTANT, message.content(), 0));
                    }
                    message.toolCalls().forEach(call -> transcript.add(new ChatMessage(
                            ChatMessage.Kind.TOOL,
                            "%s(%s)".formatted(call.name(), toolArgumentsPreview(call.arguments())),
                            0)));
                }
                case TOOL -> message.toolResults().forEach(result -> transcript.add(new ChatMessage(
                        ChatMessage.Kind.TOOL_RESULT,
                        result.content(),
                        0,
                        result.isError())));
            }
        }
        committedUpTo = 0;
    }

    private void cancelResume() {
        resumeSessions = List.of();
        resumeQuery = "";
        resumeCursor = 0;
        state = AppState.CHAT;
    }

    private UpdateResult startTurn(String text, boolean showUserMessage) {
        promptSession.clearTaskSkills();
        Command userOutput = Command.none();
        if (showUserMessage) {
            userOutput = commitMessage(new ChatMessage(ChatMessage.Kind.USER, text, 0));
        }
        conversation.addUserMessage(text);
        state = AppState.SKILL_MATCHING;
        streamBuffer.setLength(0);
        currentTools.clear();
        currentIteration = 0;
        requestStartedAt = Instant.now();
        turnCancellation = CancellationToken.childOf(applicationCancellation);
        CancellationToken cancellation = turnCancellation;
        Command start = Command.run(program -> matchSkillsThenStart(program, text, cancellation));
        Command tick = Command.tick(Duration.ofMillis(250));
        return new UpdateResult(this, showUserMessage
                ? Command.batch(userOutput, start, tick)
                : Command.batch(start, tick));
    }

    private void matchSkillsThenStart(
            com.mewcode.tui.tea.Program program,
            String userRequest,
            CancellationToken cancellation) {
        Thread.ofVirtual().name("mewcode-skill-matcher").start(() -> {
            SkillMatchResult result = skillMatcher.match(
                    client,
                    userRequest,
                    skillCatalog.matchingCandidates(),
                    cancellation);
            program.send(new SkillMatchMessage(cancellation, result));
        });
    }

    private UpdateResult handleSkillMatch(SkillMatchMessage matched) {
        if (state != AppState.SKILL_MATCHING || matched.cancellation() != turnCancellation) {
            return UpdateResult.unchanged(this);
        }
        if (turnCancellation.isCancelled()) {
            finishTurn();
            return UpdateResult.unchanged(this);
        }

        SkillMatchResult result = matched.result();
        result.warning().ifPresent(message -> System.err.println("[skill] warn: " + message));
        List<String> loaded = result.skillNames().stream()
                .filter(name -> skillCatalog.getFull(name).isPresent())
                .toList();
        String activeSkills = skillCatalog.buildActiveContext(new LinkedHashSet<>(loaded));
        if (!activeSkills.isBlank()) {
            promptSession.setTaskSkills(activeSkills);
        }

        state = AppState.STREAMING;
        Command start = Command.run(program -> consumeAgent(program, turnCancellation));
        Command tick = Command.tick(Duration.ofMillis(250));
        if (loaded.isEmpty() || activeSkills.isBlank()) {
            return new UpdateResult(this, Command.batch(start, tick));
        }
        return new UpdateResult(this, Command.batch(
                Command.println(Styles.MUTED + "自动加载 Skill：" + String.join(", ", loaded) + Style.RESET),
                start,
                tick));
    }

    private UpdateResult startSkillTurn(String skillName, String arguments) {
        SkillCatalog.Skill skill = skillCatalog.getFull(skillName).orElse(null);
        if (skill == null) {
            return new UpdateResult(
                    this,
                Command.println(Styles.ERROR + "Skill 不存在或无法读取：" + skillName + Style.RESET));
        }
        if ("fork".equalsIgnoreCase(skill.meta().mode())) {
            return startForkSkillTurn(skill, arguments);
        }
        conversation.addUserMessage(skill.promptBody());
        if (arguments != null && !arguments.isBlank()) {
            conversation.addUserMessage(arguments);
        }
        state = AppState.STREAMING;
        streamBuffer.setLength(0);
        currentTools.clear();
        currentIteration = 0;
        requestStartedAt = Instant.now();
        turnCancellation = CancellationToken.childOf(applicationCancellation);
        Command start = Command.run(program -> consumeAgent(program, turnCancellation));
        Command tick = Command.tick(Duration.ofMillis(250));
        return new UpdateResult(this, Command.batch(
                Command.println(Styles.MUTED + "skill(%s) Successfully loaded skill".formatted(skillName) + Style.RESET),
                start,
                tick));
    }

    private UpdateResult startForkSkillTurn(SkillCatalog.Skill skill, String arguments) {
        String body = new com.mewcode.skill.SkillExecutor()
                .executeInline(skill, arguments, new com.mewcode.skill.SkillHost() {
                    @Override public void activateSkill(String name, String text) { }
                    @Override public void recordSkillInvocation(String name, String text) { }
                });
        state = AppState.STREAMING;
        streamBuffer.setLength(0);
        currentTools.clear();
        currentIteration = 0;
        requestStartedAt = Instant.now();
        turnCancellation = CancellationToken.childOf(applicationCancellation);
        Command start = Command.run(program -> runForkSkill(program, skill, body));
        return new UpdateResult(this, Command.batch(Command.tick(Duration.ofMillis(250)), start));
    }

    private void runForkSkill(
            com.mewcode.tui.tea.Program program,
            SkillCatalog.Skill skill,
            String body) {
        Thread.ofVirtual().name("mewcode-skill-fork").start(() -> {
            List<com.mewcode.conversation.Message> parent = conversation.getMessages();
            List<com.mewcode.conversation.Message> seed = switch (skill.meta().forkContext()) {
                case "full" -> parent;
                case "recent" -> parent.subList(Math.max(0, parent.size() - 5), parent.size());
                default -> List.of();
            };
            ConversationManager childConversation = ConversationManager.fromMessages(seed, null, null);
            try {
                Agent child = new Agent(
                        agent.childClientFor(skill.meta().model()),
                        registry,
                        new PromptSession(),
                        permissionEngine,
                        SessionRuntime.createDefault(),
                        null,
                        new CancellationToken(),
                        hookEngine,
                        new Agent.AgentOptions(
                                Filter.applyAgentToolFilter(new Filter.Params(
                                        registry.names(), Source.BUILTIN, false, List.of(), List.of(), false)),
                                "",
                                25,
                                Mode.DEFAULT,
                                false,
                                null));
                String result = child.runToCompletion(new AtomicBoolean(), childConversation, body, null);
                program.send(new StreamEventMessage(new StreamEvent.TextDelta(result)));
                program.send(new StreamEventMessage(new StreamEvent.StreamEnd("stop", 0)));
            } catch (Exception exception) {
                String message = safeMessage(exception);
                program.send(new StreamEventMessage(new StreamEvent.Error(message, exception)));
            }
        });
    }

    private void consumeAgent(com.mewcode.tui.tea.Program program, CancellationToken cancellation) {
        Thread.ofVirtual().name("mewcode-event-bridge").start(() -> {
            agent.setToolContext(ToolContext.root().withCwd(effectiveCwd()));
            BlockingQueue<AgentEvent> events = agent.run(conversation, mode, cancellation);
            try {
                while (true) {
                    AgentEvent event = events.take();
                    program.send(new AgentEventMessage(event));
                    if (event instanceof AgentEvent.Done) {
                        return;
                    }
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                program.send(new AgentEventMessage(new AgentEvent.Failed("模型请求已中断")));
                program.send(new AgentEventMessage(
                        new AgentEvent.Done(0, CompletionReason.STREAM_ERROR)));
            }
        });
    }

    private UpdateResult handleAgentEvent(AgentEvent event) {
        if (event instanceof CompactEvent compact) {
            return new UpdateResult(
                    this,
                    Command.println(Styles.MUTED + Commands.formatCompactNotice(compact) + Style.RESET));
        }
        if (event instanceof AgentEvent.Text text) {
            streamBuffer.append(text.delta());
            return UpdateResult.unchanged(this);
        }
        if (event instanceof AgentEvent.Decision decision) {
            return new UpdateResult(
                    this,
                    Command.println(Styles.MUTED + formatDecision(decision) + Style.RESET));
        }
        if (event instanceof AgentEvent.ToolStarted started) {
            Command command = commitPreamble();
            currentTools.add(new ToolDisplay(started.name(), started.argumentsPreview()));
            return new UpdateResult(this, command);
        }
        if (event instanceof AgentEvent.ToolFinished finished) {
            ToolDisplay display = currentTools.isEmpty()
                    ? new ToolDisplay(finished.name(), finished.argumentsPreview())
                    : currentTools.removeFirst();
            ChatMessage tool = new ChatMessage(
                    ChatMessage.Kind.TOOL,
                    "%s(%s)".formatted(finished.name(), display.argumentsPreview()),
                    0);
            ChatMessage result = new ChatMessage(
                    ChatMessage.Kind.TOOL_RESULT,
                    finished.result(),
                    0,
                    finished.isError());
            return new UpdateResult(this, commitMessages(List.of(tool, result)));
        }
        if (event instanceof AgentEvent.UsageReported usage) {
            totalUsage = totalUsage.plus(usage.usage());
            return UpdateResult.unchanged(this);
        }
        if (event instanceof AgentEvent.IterationStarted iteration) {
            currentIteration = iteration.iteration();
            return UpdateResult.unchanged(this);
        }
        if (event instanceof AgentEvent.Notice notice) {
            Command preamble = commitPreamble();
            return new UpdateResult(this, Command.batch(
                    preamble,
                    Command.println(Styles.MUTED + notice.message() + Style.RESET)));
        }
        if (event instanceof AgentEvent.Approval approval) {
            Command preamble = commitPreamble();
            pendingApproval = approval.request();
            approvalCursor = 0;
            state = AppState.APPROVING;
            return new UpdateResult(this, preamble);
        }
        if (event instanceof AgentEvent.Done done) {
            String response = streamBuffer.toString();
            if (!response.isBlank()) {
                ChatMessage assistant = new ChatMessage(ChatMessage.Kind.ASSISTANT, response, done.elapsedMillis());
                streamBuffer.setLength(0);
                finishTurn();
                return new UpdateResult(this, commitMessage(assistant));
            }
            finishTurn();
            return UpdateResult.unchanged(this);
        }
        AgentEvent.Failed failed = (AgentEvent.Failed) event;
        Command preamble = commitPreamble();
        ChatMessage error = new ChatMessage(ChatMessage.Kind.ERROR, failed.message(), 0, true);
        return new UpdateResult(this, Command.batch(preamble, commitMessage(error)));
    }

    private Command commitPreamble() {
        if (streamBuffer.isEmpty()) {
            return Command.none();
        }
        ChatMessage preamble = new ChatMessage(ChatMessage.Kind.ASSISTANT, streamBuffer.toString(), 0);
        streamBuffer.setLength(0);
        return commitMessage(preamble);
    }

    private UpdateResult handleStreamEvent(StreamEvent event) {
        if (event instanceof StreamEvent.TextDelta delta) {
            streamBuffer.append(delta.text());
            return UpdateResult.unchanged(this);
        }
        if (event instanceof StreamEvent.ThinkingDelta) {
            return UpdateResult.unchanged(this);
        }
        if (event instanceof StreamEvent.StreamEnd end) {
            String response = streamBuffer.toString();
            conversation.addAssistantMessage(response);
            streamBuffer.setLength(0);
            state = AppState.CHAT;
            if (response.isBlank()) {
                return UpdateResult.unchanged(this);
            }
            return new UpdateResult(
                    this,
                    commitMessage(new ChatMessage(ChatMessage.Kind.ASSISTANT, response, end.elapsedMillis())));
        }
        StreamEvent.Error error = (StreamEvent.Error) event;
        streamBuffer.setLength(0);
        state = AppState.CHAT;
        return new UpdateResult(
                this,
                commitMessage(new ChatMessage(ChatMessage.Kind.ERROR, error.message(), 0)));
    }

    private void activate(int providerIndex) {
        activeProvider = providers.get(providerIndex);
        runtime.setContextWindow(activeProvider.effectiveContextWindow());
        client = LlmClient.create(activeProvider, PromptBuilder.buildStableSystemPrompt());
        if (writer != null) {
            writer.setModel(activeProvider.model());
        }
        if (memoryManager != null) {
            memoryManager.setClient(client, activeProvider.model());
        }
        agent = new Agent(
                client,
                registry,
                promptSession,
                permissionEngine,
                runtime,
                memoryManager,
                applicationCancellation,
                hookEngine,
                new Agent.AgentOptions(
                        leadAllowedTools,
                        leadSystemPromptSuffix,
                        0,
                        Mode.DEFAULT,
                        false,
                        activeProvider));
        registry.get("Agent").ifPresent(tool -> {
            if (tool instanceof AgentTool agentTool) {
                agentTool.setParent(agent);
            }
        });
        agent.setToolContext(ToolContext.root().withCwd(effectiveCwd()));
        wireSkillsToAgent();
    }

    private Path effectiveCwd() {
        return activeCwd == null ? workspace : activeCwd;
    }

    private void setActiveCwd(Path path) {
        activeCwd = path == null ? null : path.toAbsolutePath().normalize();
    }

    private void startTaskConsumers(com.mewcode.tui.tea.Program program) {
        Thread.ofVirtual().name("mewcode-task-notifications").start(() -> consumeTaskDone(program));
        Thread.ofVirtual().name("mewcode-task-approvals").start(() -> consumeTaskApprovals(program));
        if (teamManager != null) {
            LeadMailWatcher.start(program, teamManager, runtime);
        }
    }

    private UpdateResult handleLeadMail(LeadMailMessage message) {
        if (state != AppState.CHAT) {
            return UpdateResult.unchanged(this);
        }
        String prompt = "[team-update] 队员发来 " + message.count()
                + " 条新消息，请按 Coordinator 流程处理并向用户报告。";
        return startTurn(prompt, false);
    }

    private void consumeTaskDone(com.mewcode.tui.tea.Program program) {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                String id = taskManager.doneQueue().take();
                taskManager.get(id).ifPresent(task -> {
                    runtime.appendReminders(List.of(buildTaskNotification(task)));
                    program.send(new TaskCompletedMessage(id));
                });
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private UpdateResult handleTaskCompleted(String taskId) {
        if (taskManager == null) {
            return UpdateResult.unchanged(this);
        }
        return taskManager.get(taskId)
                .map(task -> new UpdateResult(this, Command.println(renderTaskCompletion(task))))
                .orElseGet(() -> UpdateResult.unchanged(this));
    }

    private void consumeTaskApprovals(com.mewcode.tui.tea.Program program) {
        while (!Thread.currentThread().isInterrupted()) {
            try {
                ApprovalRequest request = taskManager.approvalQueue().take();
                program.send(new AgentEventMessage(new AgentEvent.Approval(request)));
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
        }
    }

    static String buildTaskNotification(BackgroundTask task) {
        String detail = task.status() == com.mewcode.task.Status.FAILED
                ? (task.error() == null ? "未知错误"
                : (task.error().getMessage() == null ? "未知错误" : task.error().getMessage()))
                : task.result();
        return """
                <task-notification>
                Task %s (name="%s"): %s
                Result: %s
                系统要求：当用户询问任务进度、结果或“是否完成”时，必须按任务说明 Result 的关键内容。
                不得只回答“已完成”；结果过长时应提供逐任务摘要并指出可用 TaskGet 查看全文。
                </task-notification>
                """.formatted(task.id(), task.name(), task.status().name().toLowerCase(), detail);
    }

    private String renderTaskCompletion(BackgroundTask task) {
        String title = task.name().isBlank() ? task.id() : task.name();
        String status = task.status().name().toLowerCase(Locale.ROOT);
        String result = task.status() == com.mewcode.task.Status.FAILED
                ? (task.error() == null || task.error().getMessage() == null
                ? "未知错误"
                : task.error().getMessage())
                : task.result();
        return Styles.ASSISTANT + "Task completed: " + title + Style.RESET
                + "\n" + Styles.MUTED + "status=" + status + " id=" + task.id() + Style.RESET
                + "\n\n" + summarizeTaskResult(result);
    }

    private static String summarizeTaskResult(String result) {
        String text = result == null || result.isBlank() ? "(子 Agent 未返回文本结果)" : result;
        int maxChars = 6_000;
        if (text.length() <= maxChars) {
            return text;
        }
        return text.substring(0, maxChars)
                + "\n\n[结果较长，已显示前 6000 个字符；可使用 TaskGet 查看完整结果]";
    }

    private long elapsedSeconds() {
        if (requestStartedAt == null) {
            return 0;
        }
        return Duration.between(requestStartedAt, Instant.now()).toSeconds();
    }

    private String runningStatus() {
        String prefix = Styles.MUTED + SpinnerVerbs.frame(spinnerFrame);
        String elapsed = "%ds".formatted(elapsedSeconds());
        if (state == AppState.SKILL_MATCHING) {
            return prefix + " Matching skills... (" + elapsed + ")" + Style.RESET;
        }
        if (currentTools.isEmpty()) {
            String iteration = currentIteration > 0 ? " · 第 %d 轮".formatted(currentIteration) : "";
            return prefix + " Imagining... (" + elapsed + iteration + ")" + Style.RESET;
        }
        StringBuilder status = new StringBuilder();
        for (int index = 0; index < currentTools.size(); index++) {
            if (index > 0) {
                status.append('\n').append(Styles.MUTED).append("  ");
            }
            ToolDisplay tool = currentTools.get(index);
            status.append(index == 0 ? prefix : "")
                    .append(" ● ").append(tool.name()).append("(")
                    .append(tool.argumentsPreview()).append(")  Running... (")
                    .append(elapsed).append(" · 第 ").append(currentIteration).append(" 轮)");
        }
        return status.append(Style.RESET).toString();
    }

    private void cancelCurrentTurn() {
        if (pendingApproval != null) {
            pendingApproval.respond().offer(Outcome.DENY_ONCE);
            pendingApproval = null;
            state = AppState.STREAMING;
        }
        if (turnCancellation != null) {
            turnCancellation.cancel();
        }
        promptSession.clearTaskSkills();
    }

    private void finishTurn() {
        currentTools.clear();
        currentIteration = 0;
        turnCancellation = null;
        pendingApproval = null;
        approvalCursor = 0;
        promptSession.clearTaskSkills();
        state = AppState.CHAT;
    }

    private boolean isTaskActive() {
        return state == AppState.SKILL_MATCHING || state == AppState.STREAMING || state == AppState.APPROVING;
    }

    private UpdateResult updateApproving(KeyPressMessage keyPress) {
        switch (keyPress.key()) {
            case UP -> approvalCursor = Math.floorMod(approvalCursor - 1, 3);
            case DOWN -> approvalCursor = Math.floorMod(approvalCursor + 1, 3);
            case ENTER -> sendApproval(outcomeFor(approvalCursor));
            case TEXT -> {
                switch (keyPress.text()) {
                    case "1", "y" -> sendApproval(Outcome.ALLOW_ONCE);
                    case "2" -> sendApproval(Outcome.ALLOW_FOREVER);
                    case "3", "n", "d" -> sendApproval(Outcome.DENY_ONCE);
                    case "k" -> approvalCursor = Math.floorMod(approvalCursor - 1, 3);
                    case "j" -> approvalCursor = Math.floorMod(approvalCursor + 1, 3);
                    default -> {
                    }
                }
            }
            default -> {
            }
        }
        return UpdateResult.unchanged(this);
    }

    private void sendApproval(Outcome outcome) {
        if (pendingApproval == null) {
            return;
        }
        pendingApproval.respond().offer(outcome);
        pendingApproval = null;
        approvalCursor = 0;
        state = AppState.STREAMING;
    }

    private static Outcome outcomeFor(int cursor) {
        return switch (cursor) {
            case 0 -> Outcome.ALLOW_ONCE;
            case 1 -> Outcome.ALLOW_FOREVER;
            default -> Outcome.DENY_ONCE;
        };
    }

    private static Mode nextMode(Mode current) {
        Mode[] values = Mode.values();
        return values[(current.ordinal() + 1) % values.length];
    }

    private static String approvalBlock(ApprovalRequest request, int cursor) {
        String[] choices = {
                "1. 允许本次",
                "2. 永久允许（写入本地配置）",
                "3. 拒绝本次"
        };
        StringBuilder block = new StringBuilder();
        block.append(Styles.TOOL).append("◉ ").append(request.name()).append(Style.RESET)
                .append("(").append(request.arguments()).append(")\n")
                .append(Styles.MUTED).append(request.reason()).append(Style.RESET)
                .append("\n是否继续？\n");
        for (int index = 0; index < choices.length; index++) {
            block.append(index == cursor ? Styles.ASSISTANT + "> " : "  ")
                    .append(choices[index]).append(index == cursor ? Style.RESET : "")
                    .append('\n');
        }
        return block.append(Styles.MUTED)
                .append("↑↓ 选择 · 回车确认 · Esc 取消")
                .append(Style.RESET)
                .toString();
    }

    Mode modeForTest() {
        return mode;
    }

    AppState stateForTest() {
        return state;
    }

    int conversationSizeForTest() {
        return conversation.getMessages().size();
    }

    List<com.mewcode.conversation.Message> conversationMessagesForTest() {
        return conversation.getMessages();
    }

    CancellationToken turnCancellationForTest() {
        return turnCancellation;
    }

    String taskSupplementForTest() {
        return promptSession.nextSupplement(false);
    }

    String inputForTest() {
        return input.toString();
    }

    int inputCursorIndexForTest() {
        return inputCursorIndex;
    }

    void showResumeSessionsForTest(List<SessionInfo> sessions) {
        resumeSessions = List.copyOf(sessions);
        resumeQuery = "";
        resumeCursor = 0;
        state = AppState.RESUMING;
    }

    void openMemoryManagementForTest() {
        beginMemoryManagement();
    }

    private String renderMessage(ChatMessage message) {
        return switch (message.kind()) {
            case USER -> Styles.USER + "You" + Style.RESET + "\n" + message.content();
            case ASSISTANT -> Styles.ASSISTANT + "MewCode" + Style.RESET + "\n"
                    + MarkdownRenderer.render(message.content(), width)
                    + Styles.MUTED + "\nCompleted in " + formatDuration(message.elapsedMillis()) + Style.RESET;
            case TOOL -> Styles.TOOL + "● " + message.content() + Style.RESET;
            case TOOL_RESULT -> (message.isError() ? Styles.ERROR : Styles.MUTED)
                    + "  ⎿ " + truncateForToolResult(message.content()) + Style.RESET;
            case ERROR -> Styles.ERROR + "Error" + Style.RESET + "\n" + message.content();
        };
    }

    private static String truncateForToolResult(String result) {
        String normalized = result.replace("\\r\\n", "\n").replace("\\n", "\n");
        String[] lines = normalized.split("\\R", -1);
        if (lines.length <= 8) {
            return normalized.length() <= 4_000 ? normalized : normalized.substring(0, 4_000) + "\n[truncated]";
        }
        return String.join("\n", java.util.Arrays.copyOf(lines, 8)) + "\n[truncated]";
    }

    private static String toolArgumentsPreview(String arguments) {
        String normalized = arguments == null ? "" : arguments.replaceAll("\\s+", " ").strip();
        return normalized.length() <= 160 ? normalized : normalized.substring(0, 159) + "…";
    }

    private static String formatDecision(AgentEvent.Decision decision) {
        if (decision.kind() == AgentEvent.DecisionKind.FINAL_RESPONSE) {
            return "决策：直接回复";
        }
        return "决策：调用工具 " + String.join("、", decision.toolNames());
    }

    private static String formatDuration(long elapsedMillis) {
        return String.format("%.1fs", elapsedMillis / 1000.0);
    }

    private static String compactTokens(long tokens) {
        if (tokens < 1_000) {
            return Long.toString(tokens);
        }
        return "%.1fk".formatted(tokens / 1_000.0);
    }

    static String usageSummary(Usage usage) {
        StringBuilder summary = new StringBuilder("↑%s ↓%s tok".formatted(
                compactTokens(usage.inputTokens()),
                compactTokens(usage.outputTokens())));
        if (usage.cacheReadInputTokens().isPresent()) {
            summary.append("  cache r").append(compactTokens(usage.cacheReadInputTokens().getAsLong()));
        }
        if (usage.cacheCreationInputTokens().isPresent()) {
            summary.append(" c").append(compactTokens(usage.cacheCreationInputTokens().getAsLong()));
        }
        return summary.toString();
    }

    private static int renderedLineCount(StringBuilder text) {
        int lines = 0;
        for (int index = 0; index < text.length(); index++) {
            if (text.charAt(index) == '\n') {
                lines++;
            }
        }
        return lines;
    }

    private static int windowStart(int itemCount, int selectedIndex, int visibleCount) {
        if (itemCount <= 0 || visibleCount >= itemCount) {
            return 0;
        }
        int safeVisibleCount = Math.max(1, visibleCount);
        int boundedSelection = Math.max(0, Math.min(selectedIndex, itemCount - 1));
        int centered = boundedSelection - safeVisibleCount / 2;
        return Math.max(0, Math.min(centered, itemCount - safeVisibleCount));
    }

    private static int displayWidth(String text) {
        int width = 0;
        for (int offset = 0; offset < text.length(); ) {
            int codePoint = text.codePointAt(offset);
            width += codePointWidth(codePoint);
            offset += Character.charCount(codePoint);
        }
        return width;
    }

    static String visibleTail(String text, int maxRows, int rowWidth) {
        List<String> rows = new ArrayList<>();
        StringBuilder row = new StringBuilder();
        int currentWidth = 0;

        for (int offset = 0; offset < text.length(); ) {
            int codePoint = text.codePointAt(offset);
            offset += Character.charCount(codePoint);
            if (codePoint == '\r') {
                continue;
            }
            if (codePoint == '\n') {
                rows.add(row.toString());
                row.setLength(0);
                currentWidth = 0;
                continue;
            }

            int codePointWidth = codePointWidth(codePoint);
            if (currentWidth > 0 && currentWidth + codePointWidth > rowWidth) {
                rows.add(row.toString());
                row.setLength(0);
                currentWidth = 0;
            }
            row.appendCodePoint(codePoint);
            currentWidth += codePointWidth;
        }
        rows.add(row.toString());

        int firstVisibleRow = Math.max(0, rows.size() - Math.max(1, maxRows));
        return String.join("\n", rows.subList(firstVisibleRow, rows.size()));
    }

    private static int codePointWidth(int codePoint) {
        int type = Character.getType(codePoint);
        if (type == Character.NON_SPACING_MARK
                || type == Character.COMBINING_SPACING_MARK
                || type == Character.ENCLOSING_MARK) {
            return 0;
        }
        return codePoint <= 0x7F ? 1 : 2;
    }

    private void shutdown() {
        dispatchSessionEnd();
        applicationCancellation.cancel();
        cancelCurrentTurn();
        if (client != null) {
            client.close();
        }
        if (writer != null) {
            try {
                writer.close();
            } catch (IOException ignored) {
                // 退出时无法写入存档不应阻塞终端恢复。
            }
        }
    }

    private void dispatchSessionStart() {
        sessionEnded = false;
        dispatchHook(Event.SESSION_START, Map.of());
    }

    private void dispatchSessionEnd() {
        if (sessionEnded) {
            return;
        }
        dispatchHook(Event.SESSION_END, Map.of());
        sessionEnded = true;
    }

    private void dispatchSessionResume() {
        sessionEnded = false;
        dispatchHook(Event.SESSION_RESUME, Map.of());
    }

    private DispatchResult dispatchHook(Event event, Map<String, Object> extras) {
        if (hookEngine == null) {
            return DispatchResult.empty();
        }
        java.util.Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("event", event.wireName());
        payload.put("session_id", runtime.session().sessionId());
        payload.put("cwd", workspace.toString());
        payload.put("mode", mode == null ? Mode.DEFAULT.displayName() : mode.displayName());
        payload.putAll(extras);
        DispatchResult result = hookEngine.dispatch(event, new Payload(payload));
        runtime.appendReminders(result.injectedPrompts());
        return result;
    }

    private String memoryListView() {
        StringBuilder view = new StringBuilder();
        view.append(Styles.EMPHASIS).append("管理记忆").append(Style.RESET).append('\n');
        List<String> notices = new ArrayList<>();
        if (!memoryMessage.isBlank()) {
            notices.add(memoryMessage);
        }
        notices.addAll(memoryListing.warnings());
        int maxNoticeRows = Math.max(0, height - 3);
        for (int index = 0; index < Math.min(notices.size(), maxNoticeRows); index++) {
            view.append(Styles.MUTED).append(notices.get(index)).append(Style.RESET).append('\n');
        }
        List<MemoryEntry> entries = memoryListing.entries();
        if (entries.isEmpty()) {
            view.append(Styles.MUTED).append("没有可管理的记忆。").append(Style.RESET).append('\n');
        } else {
            int visibleCount = Math.max(1, height - renderedLineCount(view) - 1);
            int firstVisible = windowStart(entries.size(), memoryCursor, visibleCount);
            int lastVisible = Math.min(entries.size(), firstVisible + visibleCount);
            for (int index = firstVisible; index < lastVisible; index++) {
                MemoryEntry entry = entries.get(index);
                boolean selected = index == memoryCursor;
                if (selected) {
                    viewportAnchorRow = renderedLineCount(view);
                }
                view.append(selected ? Styles.ASSISTANT + "❯ " + Style.RESET : "  ")
                        .append(entry.scope().label())
                        .append(" · [").append(entry.note().type().wire()).append("] ")
                        .append(entry.note().title())
                        .append(Styles.MUTED)
                        .append("  ·  ")
                        .append(memorySummary(entry.note().content()))
                        .append(Style.RESET)
                        .append('\n');
            }
        }
        view.append(Styles.MUTED)
                .append("↑↓ 选择 · 回车详情 · d 删除 · Esc 返回")
                .append(Style.RESET);
        return view.toString();
    }

    private String memoryDetailView() {
        MemoryEntry entry = selectedMemory;
        if (entry == null) {
            return memoryListView();
        }
        viewportAnchorRow = 0;
        return Styles.EMPHASIS + "记忆详情" + Style.RESET + "\n"
                + Styles.MUTED + entry.scope().label() + " · " + entry.note().type().wire() + Style.RESET + "\n\n"
                + Styles.EMPHASIS + entry.note().title() + Style.RESET + "\n"
                + entry.note().content() + "\n\n"
                + Styles.MUTED + "d 删除 · Esc 返回" + Style.RESET;
    }

    private String memoryDeleteConfirmView() {
        MemoryEntry entry = selectedMemory;
        if (entry == null) {
            return memoryListView();
        }
        viewportAnchorRow = 3;
        return Styles.ERROR + "删除这条记忆？" + Style.RESET + "\n\n"
                + Styles.MUTED + entry.scope().label() + " · " + entry.note().type().wire() + Style.RESET + "\n"
                + entry.note().title() + "\n\n"
                + Styles.MUTED + "回车确认删除 · Esc 取消" + Style.RESET;
    }

    private static String memorySummary(String content) {
        String normalized = content == null ? "" : content.replaceAll("\\s+", " ").strip();
        return normalized.length() <= 80 ? normalized : normalized.substring(0, 79) + "…";
    }

    private String resumeView() {
        StringBuilder view = new StringBuilder();
        List<SessionInfo> filtered = filteredSessions();
        view.append(Styles.EMPHASIS).append("恢复会话").append(Style.RESET).append('\n');
        view.append(Styles.MUTED).append("搜索：").append(resumeQuery.isEmpty() ? "（输入关键词）" : resumeQuery)
                .append(Style.RESET).append('\n');
        if (filtered.isEmpty()) {
            view.append(Styles.MUTED).append("没有匹配的可恢复会话。").append(Style.RESET).append('\n');
        } else {
            int selectedIndex = Math.floorMod(resumeCursor, filtered.size());
            int visibleCount = Math.max(1, height - 3);
            int firstVisible = windowStart(filtered.size(), selectedIndex, visibleCount);
            int lastVisible = Math.min(filtered.size(), firstVisible + visibleCount);
            for (int index = firstVisible; index < lastVisible; index++) {
                SessionInfo session = filtered.get(index);
                boolean selected = index == selectedIndex;
                String marker = selected
                        ? Styles.ASSISTANT + "❯ " + Style.RESET
                        : "  ";
                if (selected) {
                    viewportAnchorRow = renderedLineCount(view);
                }
                view.append(marker)
                        .append(session.title())
                        .append(Styles.MUTED)
                        .append("  ·  ")
                        .append(relativeTime(session.modifiedAt()))
                        .append("  ·  ")
                        .append(session.model().isBlank() ? "unknown model" : session.model())
                        .append("  ·  ")
                        .append(formatSize(session.size()))
                        .append(Style.RESET)
                        .append('\n');
            }
        }
        view.append(Styles.MUTED)
                .append("↑↓ 选择 · 回车恢复 · Esc 取消")
                .append(Style.RESET);
        return view.toString();
    }

    private List<SessionInfo> filteredSessions() {
        String query = resumeQuery.toLowerCase(Locale.ROOT);
        return resumeSessions.stream()
                .filter(session -> session.title().toLowerCase(Locale.ROOT).contains(query))
                .toList();
    }

    private Path sessionsDirectory() {
        return workspace.resolve(".mewcode").resolve("sessions");
    }

    private static String relativeTime(Instant time) {
        Duration age = Duration.between(time, Instant.now());
        if (age.compareTo(Duration.ofMinutes(1)) < 0) {
            return "刚刚";
        }
        if (age.compareTo(Duration.ofHours(1)) < 0) {
            return "%d 分钟前".formatted(age.toMinutes());
        }
        if (age.compareTo(Duration.ofDays(1)) < 0) {
            return "%d 小时前".formatted(age.toHours());
        }
        return "%d 天前".formatted(age.toDays());
    }

    private static String formatSize(long bytes) {
        if (bytes < 1_024) {
            return bytes + " B";
        }
        if (bytes < 1_024 * 1_024) {
            return "%.1f KB".formatted(bytes / 1_024.0);
        }
        return "%.1f MB".formatted(bytes / (1024.0 * 1024.0));
    }

    private static String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? "未知错误" : message;
    }

    private record ToolDisplay(String name, String argumentsPreview) {
    }
}
