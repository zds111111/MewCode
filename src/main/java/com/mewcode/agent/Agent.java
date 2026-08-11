package com.mewcode.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.compact.CompactConstants;
import com.mewcode.compact.ContextCompactor;
import com.mewcode.compact.PromptTooLongException;
import com.mewcode.compact.Token;
import com.mewcode.config.ProviderConfig;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.conversation.Message;
import com.mewcode.hook.DispatchResult;
import com.mewcode.hook.Event;
import com.mewcode.hook.HookEngine;
import com.mewcode.hook.Payload;
import com.mewcode.llm.CancellationToken;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.StreamEvent;
import com.mewcode.llm.ToolCall;
import com.mewcode.llm.ToolDefinition;
import com.mewcode.llm.ToolResult;
import com.mewcode.llm.Usage;
import com.mewcode.memory.Manager;
import com.mewcode.prompt.PromptSession;
import com.mewcode.permission.Decision;
import com.mewcode.permission.Mode;
import com.mewcode.permission.Outcome;
import com.mewcode.permission.PermissionEngine;
import com.mewcode.prompt.PromptBuilder;
import com.mewcode.tool.ToolExecutionResult;
import com.mewcode.tool.ToolRegistry;
import com.mewcode.tool.ToolContext;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

/**
 * 负责多轮 ReAct 编排：请求模型、执行工具、回灌结果，直到任务结束。
 */
public final class Agent {
    static final int MAX_ITERATIONS = 25;
    static final int MAX_UNKNOWN_TOOL_RUNS = 3;
    static final String NOTICE_MAX_ITERATIONS = "已达最大迭代轮数 25，自动停止；可继续发消息推进。";
    static final String NOTICE_UNKNOWN_TOOLS = "连续多轮只请求未注册工具，自动停止。";
    static final String NOTICE_STREAM_ERROR = "请求出错，本轮已中断。";
    static final String NOTICE_CANCELLED = "已取消。";

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ThreadLocal<ConversationManager> TOOL_CONVERSATION = new ThreadLocal<>();
    private static final ThreadLocal<BlockingQueue<AgentEvent>> TOOL_EVENTS = new ThreadLocal<>();

    private final LlmClient client;
    private final ToolRegistry registry;
    private final PromptSession promptSession;
    private final PermissionEngine permissionEngine;
    private final SessionRuntime runtime;
    private final Manager memoryManager;
    private final CancellationToken applicationCancellation;
    private final HookEngine hookEngine;
    private volatile List<String> allowedTools;
    private volatile String systemPrompt;
    private final int maxTurns;
    private volatile Mode configuredMode;
    private final boolean dontAsk;
    private final ProviderConfig providerConfig;
    private volatile ToolContext toolContext = ToolContext.root();
    private final ReentrantLock runLock = new ReentrantLock();

    public Agent(LlmClient client, ToolRegistry registry) {
        this(
                client,
                registry,
                new PromptSession(),
                PermissionEngine.create(java.nio.file.Path.of("")),
                SessionRuntime.createDefault(),
                null,
                new CancellationToken(),
                null);
    }

    public Agent(LlmClient client, ToolRegistry registry, PromptSession promptSession) {
        this(
                client,
                registry,
                promptSession,
                PermissionEngine.create(java.nio.file.Path.of("")),
                SessionRuntime.createDefault(),
                null,
                new CancellationToken(),
                null);
    }

    public Agent(LlmClient client, ToolRegistry registry, PermissionEngine permissionEngine) {
        this(
                client,
                registry,
                new PromptSession(),
                permissionEngine,
                SessionRuntime.createDefault(),
                null,
                new CancellationToken(),
                null);
    }

    public Agent(
            LlmClient client,
            ToolRegistry registry,
            PromptSession promptSession,
            PermissionEngine permissionEngine) {
        this(
                client,
                registry,
                promptSession,
                permissionEngine,
                SessionRuntime.createDefault(),
                null,
                new CancellationToken(),
                null);
    }

    public Agent(
            LlmClient client,
            ToolRegistry registry,
            PromptSession promptSession,
            PermissionEngine permissionEngine,
            SessionRuntime runtime) {
        this(client, registry, promptSession, permissionEngine, runtime, null, new CancellationToken(), null);
    }

    public Agent(
            LlmClient client,
            ToolRegistry registry,
            PromptSession promptSession,
            PermissionEngine permissionEngine,
            SessionRuntime runtime,
            Manager memoryManager) {
        this(client, registry, promptSession, permissionEngine, runtime, memoryManager, new CancellationToken(), null);
    }

    public Agent(
            LlmClient client,
            ToolRegistry registry,
            PromptSession promptSession,
            PermissionEngine permissionEngine,
            SessionRuntime runtime,
            Manager memoryManager,
            CancellationToken applicationCancellation) {
        this(
                client,
                registry,
                promptSession,
                permissionEngine,
                runtime,
                memoryManager,
                applicationCancellation,
                null);
    }

    public Agent(
            LlmClient client,
            ToolRegistry registry,
            PromptSession promptSession,
            PermissionEngine permissionEngine,
            SessionRuntime runtime,
            Manager memoryManager,
            CancellationToken applicationCancellation,
            HookEngine hookEngine) {
        this(
                client,
                registry,
                promptSession,
                permissionEngine,
                runtime,
                memoryManager,
                applicationCancellation,
                hookEngine,
                AgentOptions.defaults());
    }

    public Agent(
            LlmClient client,
            ToolRegistry registry,
            PromptSession promptSession,
            PermissionEngine permissionEngine,
            SessionRuntime runtime,
            Manager memoryManager,
            CancellationToken applicationCancellation,
            HookEngine hookEngine,
            AgentOptions options) {
        this.client = client;
        this.registry = registry;
        this.promptSession = promptSession;
        this.permissionEngine = permissionEngine;
        this.runtime = runtime;
        this.memoryManager = memoryManager;
        this.applicationCancellation = applicationCancellation == null
                ? new CancellationToken()
                : applicationCancellation;
        this.hookEngine = hookEngine;
        AgentOptions effectiveOptions = options == null ? AgentOptions.defaults() : options;
        this.allowedTools = effectiveOptions.allowedTools() == null ? null : List.copyOf(effectiveOptions.allowedTools());
        this.systemPrompt = effectiveOptions.systemPrompt() == null ? "" : effectiveOptions.systemPrompt();
        this.maxTurns = Math.max(0, effectiveOptions.maxTurns());
        this.configuredMode = effectiveOptions.permissionMode() == null
                ? Mode.DEFAULT
                : effectiveOptions.permissionMode();
        this.dontAsk = effectiveOptions.dontAsk();
        this.providerConfig = effectiveOptions.providerConfig();
        runtime.setHookEngine(hookEngine);
    }

    /** 子 Agent 的可选运行配置。空值均表示沿用主 Agent 的默认行为。 */
    public record AgentOptions(
            List<String> allowedTools,
            String systemPrompt,
            int maxTurns,
            Mode permissionMode,
            boolean dontAsk,
            ProviderConfig providerConfig) {
        public static AgentOptions defaults() {
            return new AgentOptions(null, "", 0, Mode.DEFAULT, false, null);
        }
    }

    /** 为当前 Agent 设置工具相对路径解析的显式工作目录。 */
    public void setToolContext(ToolContext toolContext) {
        this.toolContext = toolContext == null ? ToolContext.root() : toolContext;
    }

    public ToolContext toolContext() {
        return toolContext;
    }

    /** 调整下一次队员运行使用的权限模式，用于 Team 的计划审批续派。 */
    public void setPermissionMode(Mode mode) {
        configuredMode = mode == null ? Mode.DEFAULT : mode;
    }

    public Mode permissionMode() {
        return configuredMode;
    }

    /** 覆盖 Agent 的工具白名单；null 表示允许注册表中的全部工具。 */
    public void setAllowedTools(List<String> tools) {
        allowedTools = tools == null ? null : List.copyOf(tools);
    }

    /** 在已有系统提示后追加一段运行时约束。 */
    public void appendSystemPrompt(String suffix) {
        if (suffix == null || suffix.isBlank()) {
            return;
        }
        systemPrompt = systemPrompt.isBlank() ? suffix : systemPrompt + "\n\n" + suffix;
    }

    public BlockingQueue<AgentEvent> run(ConversationManager conversation) {
        return run(conversation, Mode.DEFAULT, new CancellationToken());
    }

    public BlockingQueue<AgentEvent> run(
            ConversationManager conversation,
            Mode mode,
            CancellationToken cancellation) {
        BlockingQueue<AgentEvent> events = new LinkedBlockingQueue<>();
        Thread.ofVirtual().name("mewcode-agent").start(() -> execute(conversation, mode, cancellation, events));
        return events;
    }

    private void execute(
            ConversationManager conversation,
            Mode mode,
            CancellationToken cancellation,
            BlockingQueue<AgentEvent> events) {
        runLock.lock();
        try {
            executeLocked(conversation, mode, cancellation, events);
        } finally {
            runLock.unlock();
        }
    }

    private void executeLocked(
            ConversationManager conversation,
            Mode mode,
            CancellationToken cancellation,
            BlockingQueue<AgentEvent> events) {
        long startedAt = System.nanoTime();
        int unknownToolRuns = 0;
        List<ToolDefinition> definitions = definitionsFor(mode);
        int iterationLimit = maxTurns > 0 ? maxTurns : MAX_ITERATIONS;

        for (int iteration = 1; iteration <= iterationLimit; iteration++) {
            events.offer(new AgentEvent.IterationStarted(iteration));
            if (cancellation.isCancelled()) {
                finishCancelled(conversation, events, startedAt, iteration, mode);
                return;
            }

            toolContext.teammate().ifPresent(context -> TeamMailboxIngestor.ingest(this, runtime, context));
            long estimated = Token.estimateTokens(
                    runtime.usageAnchor(), conversation.getMessages(), runtime.anchorMessageCount());
            int autoThreshold = runtime.contextWindow()
                    - CompactConstants.SUMMARY_RESERVE
                    - CompactConstants.AUTO_SAFETY_MARGIN;
            boolean autoCompact = autoThreshold > 0
                    && estimated >= autoThreshold
                    && !runtime.autoTracking().tripped();
            if (autoCompact) {
                events.offer(new CompactEvent(CompactEvent.Phase.BEFORE_AUTO, 0, 0, null));
            }
            dispatchHook(Event.PRE_COMPACT, mode, Map.of("trigger", "auto"));
            ContextCompactor.Result managed = ContextCompactor.manage(
                    conversation,
                    client,
                    definitions,
                    runtime,
                    ContextCompactor.TriggerKind.AUTO,
                    cancellation);
            dispatchHook(Event.POST_COMPACT, mode, Map.of(
                    "trigger", "auto",
                    "before_tokens", managed.beforeTokens(),
                    "after_tokens", managed.afterTokens()));
            if (autoCompact) {
                events.offer(new CompactEvent(
                        CompactEvent.Phase.AFTER_AUTO,
                        managed.beforeTokens(),
                        managed.afterTokens(),
                        managed.error()));
            }

            boolean emergencyRetried = false;
            StreamOutcome outcome = streamOnce(conversation, definitions, mode, cancellation, events);
            if (isPromptTooLong(outcome) && !emergencyRetried) {
                events.offer(new CompactEvent(CompactEvent.Phase.BEFORE_EMERGENCY, 0, 0, null));
                dispatchHook(Event.PRE_COMPACT, mode, Map.of("trigger", "emergency"));
                ContextCompactor.Result emergency = ContextCompactor.manage(
                        conversation,
                        client,
                        definitions,
                        runtime,
                        ContextCompactor.TriggerKind.EMERGENCY,
                        cancellation);
                dispatchHook(Event.POST_COMPACT, mode, Map.of(
                        "trigger", "emergency",
                        "before_tokens", emergency.beforeTokens(),
                        "after_tokens", emergency.afterTokens()));
                events.offer(new CompactEvent(
                        CompactEvent.Phase.AFTER_EMERGENCY,
                        emergency.beforeTokens(),
                        emergency.afterTokens(),
                        emergency.error()));
                if (emergency.succeeded()) {
                    runtime.resetAnchor();
                    long afterEmergency = Token.estimateMessages(conversation.getMessages());
                    if (afterEmergency < runtime.contextWindow() - CompactConstants.MANUAL_SAFETY_MARGIN) {
                        emergencyRetried = true;
                        outcome = streamOnce(conversation, definitions, mode, cancellation, events);
                    }
                }
            }
            if (outcome.usage() != null) {
                events.offer(new AgentEvent.UsageReported(outcome.usage()));
                runtime.updateAnchor(Token.usageAnchor(outcome.usage()), conversation.getMessages().size());
            }
            if (outcome.cancelled()) {
                finalizeCancelledCalls(conversation, outcome.toolCalls());
                finishCancelled(conversation, events, startedAt, iteration, mode);
                return;
            }
            if (outcome.errorMessage() != null) {
                finalizeCancelledCalls(conversation, outcome.toolCalls());
                dispatchHook(Event.NOTIFICATION, mode, Map.of(
                        "kind", "stream_error",
                        "detail", outcome.errorMessage()));
                events.offer(new AgentEvent.Failed(outcome.errorMessage()));
                finishWithNotice(
                        conversation,
                        events,
                        NOTICE_STREAM_ERROR,
                        CompletionReason.STREAM_ERROR,
                        startedAt,
                        iteration,
                        mode);
                return;
            }

            if (outcome.toolCalls().isEmpty()) {
                events.offer(new AgentEvent.Decision(AgentEvent.DecisionKind.FINAL_RESPONSE, List.of()));
                String finalText = ensureFinalText(outcome.text(), events);
                conversation.addAssistantMessage(finalText);
                triggerMemoryUpdate(conversation);
                dispatchHook(Event.STOP, mode, Map.of("iter", iteration));
                events.offer(new AgentEvent.Done(elapsedMillis(startedAt), CompletionReason.NATURAL));
                return;
            }

            events.offer(new AgentEvent.Decision(
                    AgentEvent.DecisionKind.TOOL_CALLS,
                    outcome.toolCalls().stream().map(ToolCall::name).toList()));
            conversation.addAssistantToolCalls(outcome.text(), outcome.toolCalls());
            unknownToolRuns = allUnknown(outcome.toolCalls()) ? unknownToolRuns + 1 : 0;
            BatchOutcome batch = executeBatched(conversation, outcome.toolCalls(), mode, cancellation, events);
            recordReadFiles(outcome.toolCalls(), batch.results());
            conversation.addToolResults(batch.results());
            if (!batch.completed()) {
                finishCancelled(conversation, events, startedAt, iteration, mode);
                return;
            }
            if (unknownToolRuns >= MAX_UNKNOWN_TOOL_RUNS) {
                finishWithNotice(
                        conversation,
                        events,
                        NOTICE_UNKNOWN_TOOLS,
                        CompletionReason.UNKNOWN_TOOLS,
                        startedAt,
                        iteration,
                        mode);
                return;
            }
        }

        finishWithNotice(
                conversation,
                events,
                NOTICE_MAX_ITERATIONS,
                CompletionReason.MAX_ITERATIONS,
                startedAt,
            iterationLimit,
            mode);
    }

    /**
     * 同步运行子 Agent，直到自然完成、取消或达到轮次上限。
     * task 为空时假定调用方已经把用户消息写入 conversation。
     */
    public String runToCompletion(
            AtomicBoolean cancelFlag,
            ConversationManager conversation,
            String task,
            BlockingQueue<AgentEvent> forwardedEvents) throws InterruptedException {
        if (task != null && !task.isBlank()) {
            conversation.addUserMessage(task);
        }
        CancellationToken cancellation = new CancellationToken();
        Thread watcher = Thread.ofVirtual().name("mewcode-subagent-cancel").start(() -> {
            while (!cancellation.isCancelled()) {
                if (cancelFlag != null && cancelFlag.get()) {
                    cancellation.cancel();
                    return;
                }
                try {
                    Thread.sleep(25);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        });
        toolContext.teammate().ifPresent(context -> TeamMailboxIngestor.ingest(this, runtime, context));
        BlockingQueue<AgentEvent> events = run(conversation, configuredMode, cancellation);
        String failureMessage = null;
        try {
            while (true) {
                AgentEvent event = events.take();
                if (forwardedEvents != null) {
                    forwardedEvents.offer(event);
                }
                if (event instanceof AgentEvent.Failed failed) {
                    failureMessage = failed.message();
                    continue;
                }
                if (event instanceof AgentEvent.Done done) {
                    if (done.reason() == CompletionReason.STREAM_ERROR) {
                        throw new IllegalStateException(
                                failureMessage == null || failureMessage.isBlank()
                                        ? NOTICE_STREAM_ERROR
                                        : failureMessage);
                    }
                    if (done.reason() == CompletionReason.CANCELLED) {
                        throw new CancellationException(NOTICE_CANCELLED);
                    }
                    return conversation.getMessages().isEmpty()
                            ? ""
                            : conversation.getMessages().getLast().content();
                }
            }
        } finally {
            cancellation.cancel();
            watcher.interrupt();
        }
    }

    public LlmClient childClientFor(String model) {
        if (model == null || model.isBlank() || "inherit".equalsIgnoreCase(model.strip())
                || (providerConfig != null && providerConfig.model().equals(model.strip()))) {
            return client;
        }
        if (providerConfig == null) {
            throw new IllegalStateException("当前 Agent 没有 ProviderConfig，无法覆盖子 Agent 模型");
        }
        return LlmClient.create(providerConfig.withModel(model), PromptBuilder.buildStableSystemPrompt());
    }

    public ToolRegistry toolRegistry() {
        return registry;
    }

    public PermissionEngine permissionEngine() {
        return permissionEngine;
    }

    public HookEngine hookEngine() {
        return hookEngine;
    }

    public int contextWindow() {
        return runtime.contextWindow();
    }

    static ConversationManager currentToolConversation() {
        return TOOL_CONVERSATION.get();
    }

    static BlockingQueue<AgentEvent> currentToolEvents() {
        return TOOL_EVENTS.get();
    }

    private StreamOutcome streamOnce(
            ConversationManager conversation,
            List<ToolDefinition> definitions,
            Mode mode,
            CancellationToken cancellation,
            BlockingQueue<AgentEvent> output) {
        String supplement = promptSession.nextSupplement(mode == Mode.PLAN);
        if (!systemPrompt.isBlank()) {
            supplement = systemPrompt + "\n\n" + supplement;
        }
        DispatchResult preUser = dispatchHook(Event.PRE_USER_MESSAGE, mode, Map.of(
                "prompt", latestUserMessage(conversation)));
        List<String> reminders = runtime.takeReminders();
        if (!reminders.isEmpty()) {
            supplement += "\n\n<mewcode-hook-reminders>\n"
                    + String.join("\n\n", reminders)
                    + "\n</mewcode-hook-reminders>";
        }
        List<String> systemSupplements = List.of(supplement);
        BlockingQueue<StreamEvent> stream = client.stream(
                conversation,
                definitions,
                systemSupplements,
                cancellation);
        StringBuilder text = new StringBuilder();
        List<ToolCall> calls = new ArrayList<>();
        Usage usage = null;
        try {
            while (true) {
                if (cancellation.isCancelled()) {
                    return new StreamOutcome(text.toString(), List.copyOf(calls), usage, true, null, null);
                }
                StreamEvent event = stream.poll(100, TimeUnit.MILLISECONDS);
                if (event == null) {
                    continue;
                }
                if (event instanceof StreamEvent.TextDelta delta) {
                    text.append(delta.text());
                    output.offer(new AgentEvent.Text(delta.text()));
                } else if (event instanceof StreamEvent.ThinkingDelta) {
                    // 私有推理不写入会话、日志或 UI；公开轨迹由 Decision 事件表达。
                } else if (event instanceof StreamEvent.ToolCallComplete complete) {
                    calls.add(complete.toolCall());
                } else if (event instanceof StreamEvent.UsageEvent usageEvent) {
                    usage = usageEvent.usage();
                } else if (event instanceof StreamEvent.StreamEnd) {
                    return new StreamOutcome(text.toString(), List.copyOf(calls), usage, false, null, null);
                } else if (event instanceof StreamEvent.Error error) {
                    return new StreamOutcome(
                            text.toString(),
                            List.copyOf(calls),
                            usage,
                            false,
                            error.message(),
                            error.cause());
                }
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return new StreamOutcome(text.toString(), List.copyOf(calls), usage, true, null, null);
        }
    }

    private BatchOutcome executeBatched(
            ConversationManager conversation,
            List<ToolCall> calls,
            Mode mode,
            CancellationToken cancellation,
            BlockingQueue<AgentEvent> events) {
        ToolResult[] results = new ToolResult[calls.size()];
        int index = 0;
        while (index < calls.size()) {
            if (cancellation.isCancelled()) {
                fillCancelled(calls, results, index, events);
                return new BatchOutcome(List.of(results), false);
            }

            if (registry.isReadOnly(calls.get(index).name())) {
                int end = index + 1;
                while (end < calls.size() && registry.isReadOnly(calls.get(end).name())) {
                    end++;
                }
                if (!executeReadOnlyBatch(conversation, calls, index, end, results, mode, cancellation, events)) {
                    return new BatchOutcome(List.of(results), false);
                }
                index = end;
                continue;
            }

            ToolCall call = calls.get(index);
            String preview = preview(call.arguments());
            if (!isToolAllowed(call.name())) {
                results[index] = denied(call, preview, "该子 Agent 无权调用工具：" + call.name(), events);
                dispatchPostTool(call, results[index], mode);
                index++;
                continue;
            }
            DispatchResult preTool = dispatchHook(Event.PRE_TOOL_USE, mode, toolPayload(call));
            if (preTool.blocked()) {
                results[index] = hookBlocked(call, preview, preTool, events);
                dispatchPostTool(call, results[index], mode);
                index++;
                continue;
            }
            PermissionEngine.CheckResult check = permissionEngine.check(mode, call, false);
            if (check.decision() == Decision.DENY) {
                results[index] = denied(call, preview, check.reason(), events);
            } else {
                if (check.decision() == Decision.ASK && !dontAsk) {
                    Outcome outcome = requestApproval(call, check.reason(), mode, cancellation, events);
                    if (outcome == null || cancellation.isCancelled()) {
                        fillCancelled(calls, results, index, events);
                        return new BatchOutcome(List.of(results), false);
                    }
                    if (outcome == Outcome.DENY_ONCE) {
                        results[index] = denied(call, preview, "用户拒绝本次工具调用", events);
                        dispatchPostTool(call, results[index], mode);
                        index++;
                        continue;
                    }
                    if (outcome == Outcome.ALLOW_FOREVER) {
                        try {
                            permissionEngine.persistLocalAllow(call);
                        } catch (java.io.IOException exception) {
                            events.offer(new AgentEvent.Notice("无法保存永久允许规则：" + safeMessage(exception)));
                        }
                    }
                }
                events.offer(new AgentEvent.ToolStarted(call.name(), preview));
                ToolExecutionResult result = executeWithTimeout(call, cancellation, conversation, events);
                results[index] = new ToolResult(call.id(), result.content(), result.isError());
                events.offer(new AgentEvent.ToolFinished(
                        call.name(), preview, result.content(), result.isError()));
            }
            dispatchPostTool(call, results[index], mode);
            if (cancellation.isCancelled()) {
                fillCancelled(calls, results, index + 1, events);
                return new BatchOutcome(List.of(results), false);
            }
            index++;
        }
        return new BatchOutcome(List.of(results), true);
    }

    private boolean executeReadOnlyBatch(
            ConversationManager conversation,
            List<ToolCall> calls,
            int start,
            int end,
            ToolResult[] results,
            Mode mode,
            CancellationToken cancellation,
            BlockingQueue<AgentEvent> events) {
        List<String> previews = new ArrayList<>();
        List<Integer> executable = new ArrayList<>();
        boolean[] alreadyFinished = new boolean[end - start];
        for (int index = start; index < end; index++) {
            ToolCall call = calls.get(index);
            String preview = preview(call.arguments());
            previews.add(preview);
            if (!isToolAllowed(call.name())) {
                results[index] = denied(call, preview, "该子 Agent 无权调用工具：" + call.name(), events);
                alreadyFinished[index - start] = true;
                dispatchPostTool(call, results[index], mode);
                continue;
            }
            DispatchResult preTool = dispatchHook(Event.PRE_TOOL_USE, mode, toolPayload(call));
            if (preTool.blocked()) {
                results[index] = hookBlocked(call, preview, preTool, events);
                alreadyFinished[index - start] = true;
                dispatchPostTool(call, results[index], mode);
                continue;
            }
            events.offer(new AgentEvent.ToolStarted(call.name(), preview));
            PermissionEngine.CheckResult check = permissionEngine.check(mode, call, true);
            if (check.decision() == Decision.DENY) {
                results[index] = new ToolResult(call.id(), check.reason(), true);
            } else {
                executable.add(index);
            }
        }

        try (ExecutorService executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            List<Future<ToolExecutionResult>> futures = new ArrayList<>(executable.size());
            for (int index : executable) {
                ToolCall call = calls.get(index);
                futures.add(executor.submit(() -> executeRegistryTool(call, conversation, events)));
            }

            for (int position = 0; position < executable.size(); position++) {
                int index = executable.get(position);
                ToolExecutionResult result = awaitResult(
                        futures.get(position), cancellation, ToolRegistry.DEFAULT_TIMEOUT);
                ToolCall call = calls.get(index);
                results[index] = new ToolResult(call.id(), result.content(), result.isError());
            }
        }

        for (int index = start; index < end; index++) {
            ToolCall call = calls.get(index);
            ToolResult result = results[index];
            if (!alreadyFinished[index - start]) {
                events.offer(new AgentEvent.ToolFinished(
                        call.name(), previews.get(index - start), result.content(), result.isError()));
                dispatchPostTool(call, result, mode);
            }
        }
        if (cancellation.isCancelled()) {
            return false;
        }
        return true;
    }

    private Outcome requestApproval(
            ToolCall call,
            String reason,
            Mode mode,
            CancellationToken cancellation,
            BlockingQueue<AgentEvent> events) {
        BlockingQueue<Outcome> respond = new ArrayBlockingQueue<>(1);
        try (CancellationToken.Registration ignored = cancellation.onCancel(
                () -> respond.offer(Outcome.DENY_ONCE))) {
            dispatchHook(Event.NOTIFICATION, mode, Map.of(
                    "kind", "approval",
                    "detail", call.name()));
            events.offer(new AgentEvent.Approval(
                    new ApprovalRequest(call.name(), preview(call.arguments()), reason, respond)));
            Outcome outcome = respond.take();
            return cancellation.isCancelled() ? null : outcome;
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            return null;
        }
    }

    private static ToolResult denied(
            ToolCall call,
            String preview,
            String reason,
            BlockingQueue<AgentEvent> events) {
        events.offer(new AgentEvent.ToolStarted(call.name(), preview));
        events.offer(new AgentEvent.ToolFinished(call.name(), preview, reason, true));
        return new ToolResult(call.id(), reason, true);
    }

    private static ToolResult hookBlocked(
            ToolCall call,
            String preview,
            DispatchResult result,
            BlockingQueue<AgentEvent> events) {
        String reason = "[hook %s] %s".formatted(result.blockingHookName(), result.reason());
        events.offer(new AgentEvent.ToolStarted(call.name(), preview));
        events.offer(new AgentEvent.ToolFinished(call.name(), preview, reason, true));
        return new ToolResult(call.id(), reason, true);
    }

    private ToolExecutionResult executeWithTimeout(
            ToolCall call,
            CancellationToken cancellation,
            ConversationManager conversation,
            BlockingQueue<AgentEvent> events) {
        try (ExecutorService executor = java.util.concurrent.Executors.newVirtualThreadPerTaskExecutor()) {
            Future<ToolExecutionResult> future = executor.submit(
                    () -> executeRegistryTool(call, conversation, events));
            return awaitResult(future, cancellation, "Agent".equals(call.name())
                    ? Duration.ofMinutes(3)
                    : ToolRegistry.DEFAULT_TIMEOUT);
        }
    }

    private static ToolExecutionResult awaitResult(
            Future<ToolExecutionResult> future,
            CancellationToken cancellation,
            Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (true) {
            if (cancellation.isCancelled()) {
                future.cancel(true);
                return ToolExecutionResult.error(NOTICE_CANCELLED);
            }
            long remainingNanos = deadline - System.nanoTime();
            if (remainingNanos <= 0) {
                future.cancel(true);
                return ToolExecutionResult.error("工具执行超时");
            }
            try {
                return future.get(Math.min(remainingNanos, TimeUnit.MILLISECONDS.toNanos(100)), TimeUnit.NANOSECONDS);
            } catch (TimeoutException ignored) {
                // 周期性检查取消信号与超时。
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
                future.cancel(true);
                return ToolExecutionResult.error("工具执行被中断");
            } catch (CancellationException exception) {
                return ToolExecutionResult.error(cancellation.isCancelled() ? NOTICE_CANCELLED : "工具执行被取消");
            } catch (Exception exception) {
                return ToolExecutionResult.error("工具执行失败：" + safeMessage(exception));
            }
        }
    }

    private ToolExecutionResult executeRegistryTool(
            ToolCall call,
            ConversationManager conversation,
            BlockingQueue<AgentEvent> events) {
        ConversationManager previousConversation = TOOL_CONVERSATION.get();
        BlockingQueue<AgentEvent> previousEvents = TOOL_EVENTS.get();
        TOOL_CONVERSATION.set(conversation);
        TOOL_EVENTS.set(events);
        try {
            return registry.execute(
                    call.name(),
                    call.arguments(),
                    toolContext.withSession(runtime.session()));
        } finally {
            if (previousConversation == null) {
                TOOL_CONVERSATION.remove();
            } else {
                TOOL_CONVERSATION.set(previousConversation);
            }
            if (previousEvents == null) {
                TOOL_EVENTS.remove();
            } else {
                TOOL_EVENTS.set(previousEvents);
            }
        }
    }

    private void fillCancelled(
            List<ToolCall> calls,
            ToolResult[] results,
            int start,
            BlockingQueue<AgentEvent> events) {
        for (int index = start; index < calls.size(); index++) {
            if (results[index] != null) {
                continue;
            }
            ToolCall call = calls.get(index);
            String preview = preview(call.arguments());
            ToolExecutionResult cancelled = ToolExecutionResult.error(NOTICE_CANCELLED);
            results[index] = new ToolResult(call.id(), cancelled.content(), true);
            events.offer(new AgentEvent.ToolStarted(call.name(), preview));
            events.offer(new AgentEvent.ToolFinished(call.name(), preview, cancelled.content(), true));
        }
    }

    private void finalizeCancelledCalls(ConversationManager conversation, List<ToolCall> calls) {
        if (calls.isEmpty()) {
            return;
        }
        conversation.addAssistantToolCalls("", calls);
        conversation.addToolResults(calls.stream()
                .map(call -> new ToolResult(call.id(), NOTICE_CANCELLED, true))
                .toList());
    }

    /** 读取工具成功后从磁盘重新读取纯文本，避免把行号前缀写入恢复快照。 */
    private void recordReadFiles(List<ToolCall> calls, List<ToolResult> results) {
        for (int index = 0; index < calls.size() && index < results.size(); index++) {
            ToolCall call = calls.get(index);
            ToolResult result = results.get(index);
            if (result == null || result.isError() || !"read_file".equals(call.name())) {
                continue;
            }
            try {
                JsonNode arguments = JSON.readTree(call.arguments());
                if (!arguments.hasNonNull("path")) {
                    continue;
                }
                Path path = Path.of(arguments.get("path").asText());
                runtime.recovery().recordFile(path.toString(), Files.readString(path));
            } catch (Exception ignored) {
                // 恢复快照失败不影响已经完成的工具调用。
            }
        }
    }

    private static boolean isPromptTooLong(StreamOutcome outcome) {
        return outcome.errorMessage() != null
                && (PromptTooLongException.matches(outcome.errorCause())
                || PromptTooLongException.matches(new RuntimeException(outcome.errorMessage())));
    }

    private void triggerMemoryUpdate(ConversationManager conversation) {
        if (memoryManager == null) {
            return;
        }
        List<Message> recent = recentTurn(conversation.getMessages());
        long turn = runtime.incrementTurnCount();
        if (turn % 5 == 0 || hasMemorySignal(recent)) {
            memoryManager.updateAsync(recent, applicationCancellation);
        }
    }

    private static List<Message> recentTurn(List<Message> messages) {
        int start = 0;
        for (int index = messages.size() - 1; index >= 0; index--) {
            if (messages.get(index).role() == Message.Role.USER) {
                start = index;
                break;
            }
        }
        return List.copyOf(messages.subList(start, messages.size()));
    }

    private static boolean hasMemorySignal(List<Message> messages) {
        return messages.stream()
                .filter(message -> message.role() == Message.Role.USER)
                .map(Message::content)
                .anyMatch(text -> {
                    String normalized = text.toLowerCase(java.util.Locale.ROOT);
                    return normalized.contains("记住")
                            || normalized.contains("记忆")
                            || normalized.contains("别忘")
                            || normalized.contains("remember")
                            || normalized.contains("memo");
                });
    }

    public ForceCompactResult runForceCompact(ConversationManager conversation, Mode mode) {
        runLock.lock();
        try {
            List<ToolDefinition> definitions = mode == Mode.PLAN
                    ? registry.readOnlyDefinitions()
                    : registry.definitions();
            dispatchHook(Event.PRE_COMPACT, mode, Map.of("trigger", "manual"));
            ContextCompactor.Result result = ContextCompactor.manage(
                    conversation,
                    client,
                    definitions,
                    runtime,
                    ContextCompactor.TriggerKind.MANUAL,
                    CancellationToken.childOf(applicationCancellation));
            dispatchHook(Event.POST_COMPACT, mode, Map.of(
                    "trigger", "manual",
                    "before_tokens", result.beforeTokens(),
                    "after_tokens", result.afterTokens()));
            return new ForceCompactResult(result.beforeTokens(), result.afterTokens(), result.error());
        } finally {
            runLock.unlock();
        }
    }

    public record ForceCompactResult(long beforeTokens, long afterTokens, Throwable error) {
    }

    private void finishCancelled(
            ConversationManager conversation,
            BlockingQueue<AgentEvent> events,
            long startedAt,
            int iteration,
            Mode mode) {
        finishWithNotice(
                conversation,
                events,
                NOTICE_CANCELLED,
                CompletionReason.CANCELLED,
                startedAt,
                iteration,
                mode);
    }

    private void finishWithNotice(
            ConversationManager conversation,
            BlockingQueue<AgentEvent> events,
            String notice,
            CompletionReason reason,
            long startedAt,
            int iteration,
            Mode mode) {
        ensureAssistantTail(conversation, notice);
        events.offer(new AgentEvent.Notice(notice));
        dispatchHook(Event.STOP, mode, Map.of("iter", iteration));
        events.offer(new AgentEvent.Done(elapsedMillis(startedAt), reason));
    }

    private static void ensureAssistantTail(ConversationManager conversation, String fallback) {
        if (conversation.lastRole().orElse(null) != Message.Role.ASSISTANT) {
            conversation.addAssistantMessage(fallback);
        }
    }

    private static String ensureFinalText(String text, BlockingQueue<AgentEvent> events) {
        if (!text.isBlank()) {
            return text;
        }
        String fallback = "本轮未收到可展示的文本答复。";
        events.offer(new AgentEvent.Text(fallback));
        return fallback;
    }

    private boolean allUnknown(List<ToolCall> calls) {
        return calls.stream().allMatch(call -> !isToolAllowed(call.name()) || registry.get(call.name()).isEmpty());
    }

    private boolean isToolAllowed(String name) {
        return allowedTools == null || allowedTools.contains(name);
    }

    private static String preview(String arguments) {
        try {
            JsonNode node = JSON.readTree(arguments);
            for (String key : List.of("path", "command", "pattern")) {
                if (node.hasNonNull(key)) {
                    return truncate(node.get(key).asText(), 80);
                }
            }
        } catch (Exception ignored) {
            // 参数预览失败时保留原始 JSON 的短摘要。
        }
        return truncate(arguments, 80);
    }

    private static String truncate(String text, int maxLength) {
        return text.length() <= maxLength ? text : text.substring(0, maxLength) + "…";
    }

    private static long elapsedMillis(long startedAt) {
        return Duration.ofNanos(System.nanoTime() - startedAt).toMillis();
    }

    private static String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? "未知错误" : message;
    }

    private DispatchResult dispatchHook(Event event, Mode mode, Map<String, Object> extras) {
        if (hookEngine == null) {
            return DispatchResult.empty();
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("event", event.wireName());
        data.put("session_id", runtime.session().sessionId());
        data.put("cwd", Path.of("").toAbsolutePath().normalize().toString());
        data.put("mode", (mode == null ? Mode.DEFAULT : mode).displayName());
        if (extras != null) {
            data.putAll(extras);
        }
        DispatchResult result = hookEngine.dispatch(event, new Payload(data));
        runtime.appendReminders(result.injectedPrompts());
        return result;
    }

    private void dispatchPostTool(ToolCall call, ToolResult result, Mode mode) {
        dispatchHook(Event.POST_TOOL_USE, mode, Map.of(
                "tool_name", call.name(),
                "tool_input", toolInput(call),
                "tool_result", result.content(),
                "is_error", result.isError()));
    }

    private static Map<String, Object> toolPayload(ToolCall call) {
        return Map.of(
                "tool_name", call.name(),
                "tool_input", toolInput(call));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> toolInput(ToolCall call) {
        try {
            JsonNode parsed = JSON.readTree(call.arguments());
            if (parsed != null && parsed.isObject()) {
                return JSON.convertValue(parsed, Map.class);
            }
        } catch (Exception ignored) {
            // 无法解析时仍分派事件，让规则可按工具名匹配。
        }
        return Map.of("raw", call.arguments());
    }

    private static String latestUserMessage(ConversationManager conversation) {
        List<Message> messages = conversation.getMessages();
        for (int index = messages.size() - 1; index >= 0; index--) {
            Message message = messages.get(index);
            if (message.role() == Message.Role.USER) {
                return message.content();
            }
        }
        return "";
    }

    private List<ToolDefinition> definitionsFor(Mode mode) {
        List<ToolDefinition> available = allowedTools == null
                ? registry.definitions()
                : registry.definitionsFor(allowedTools);
        if (mode != Mode.PLAN) {
            return available;
        }
        return available.stream().filter(definition -> registry.isReadOnly(definition.name())).toList();
    }

    private record StreamOutcome(
            String text,
            List<ToolCall> toolCalls,
            Usage usage,
            boolean cancelled,
            String errorMessage,
            Throwable errorCause) {
    }

    private record BatchOutcome(List<ToolResult> results, boolean completed) {
    }
}
