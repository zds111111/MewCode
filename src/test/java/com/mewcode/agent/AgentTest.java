package com.mewcode.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.conversation.Message;
import com.mewcode.compact.state.SessionContext;
import com.mewcode.hook.Action;
import com.mewcode.hook.Event;
import com.mewcode.hook.HookEngine;
import com.mewcode.hook.HookExecutor;
import com.mewcode.hook.HookRule;
import com.mewcode.llm.CancellationToken;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.StreamEvent;
import com.mewcode.llm.ToolCall;
import com.mewcode.llm.ToolDefinition;
import com.mewcode.llm.Usage;
import com.mewcode.memory.Manager;
import com.mewcode.permission.PermissionEngine;
import com.mewcode.prompt.PromptSession;
import com.mewcode.permission.Mode;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolContext;
import com.mewcode.tool.ToolExecutionResult;
import com.mewcode.tool.ToolRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AgentTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    @Timeout(5)
    void asksForWritePermissionAndFeedsARejectionBackIntoTheNextRound() throws Exception {
        AtomicInteger executions = new AtomicInteger();
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage("尝试写入后说明结果");
        ToolRegistry registry = registry(executions, false);
        ScriptedClient client = new ScriptedClient(List.of(
                List.of(
                        new StreamEvent.ToolCallComplete(new ToolCall("write-1", "read", "{}")),
                        new StreamEvent.StreamEnd("tool_calls", 1)),
                List.of(new StreamEvent.TextDelta("已根据拒绝调整"), new StreamEvent.StreamEnd("stop", 1))));

        BlockingQueue<AgentEvent> queue = new Agent(client, registry).run(conversation);
        AgentEvent.Approval approval = null;
        while (approval == null) {
            AgentEvent event = queue.poll(2, TimeUnit.SECONDS);
            assertTrue(event != null);
            if (event instanceof AgentEvent.Approval request) {
                approval = request;
            }
        }
        approval.request().respond().offer(com.mewcode.permission.Outcome.DENY_ONCE);
        List<AgentEvent> remaining = collect(queue);

        assertEquals(0, executions.get());
        assertEquals(2, client.requestCount());
        assertTrue(conversation.getMessages().get(2).toolResults().getFirst().isError());
        assertEquals(CompletionReason.NATURAL, done(remaining).reason());
    }

    @Test
    void continuesAcrossToolRoundsUntilTheModelReturnsText() throws Exception {
        AtomicInteger executions = new AtomicInteger();
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage("读取示例文件并总结");
        ScriptedClient client = new ScriptedClient(List.of(
                List.of(
                        new StreamEvent.ToolCallComplete(new ToolCall("call-1", "read", "{\"path\":\"x\"}")),
                        new StreamEvent.UsageEvent(new Usage(10, 2)),
                        new StreamEvent.StreamEnd("tool_calls", 1)),
                List.of(
                        new StreamEvent.TextDelta("文件内容是示例。"),
                        new StreamEvent.UsageEvent(new Usage(20, 3)),
                        new StreamEvent.StreamEnd("stop", 1))));

        List<AgentEvent> events = collect(new Agent(client, registry(executions, true)).run(conversation));

        assertEquals(1, executions.get());
        assertTrue(events.stream().anyMatch(event -> event instanceof AgentEvent.IterationStarted started
                && started.iteration() == 1));
        assertTrue(events.stream().anyMatch(event -> event instanceof AgentEvent.IterationStarted started
                && started.iteration() == 2));
        assertTrue(events.stream().anyMatch(event -> event instanceof AgentEvent.ToolStarted));
        assertTrue(events.stream().anyMatch(event -> event instanceof AgentEvent.ToolFinished));
        assertEquals(2, events.stream().filter(AgentEvent.UsageReported.class::isInstance).count());
        assertEquals(
                List.of(new Usage(10, 2), new Usage(20, 3)),
                events.stream()
                        .filter(AgentEvent.UsageReported.class::isInstance)
                        .map(AgentEvent.UsageReported.class::cast)
                        .map(AgentEvent.UsageReported::usage)
                        .toList());
        assertEquals(Message.Role.ASSISTANT, conversation.getMessages().get(1).role());
        assertEquals(Message.Role.TOOL, conversation.getMessages().get(2).role());
        assertEquals("文件内容是示例。", conversation.getMessages().get(3).content());
        assertFalse(conversation.getMessages().stream()
                .anyMatch(message -> message.content().contains("mewcode-system-reminder")));
        assertEquals(CompletionReason.NATURAL, done(events).reason());
    }

    @Test
    void stopsAtTheIterationLimit() throws Exception {
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage("一直执行");
        ScriptedClient client = new ScriptedClient(List.of());
        client.repeat(List.of(
                new StreamEvent.ToolCallComplete(new ToolCall("call", "read", "{}")),
                new StreamEvent.StreamEnd("tool_calls", 1)));

        List<AgentEvent> events = collect(new Agent(client, registry(new AtomicInteger(), true)).run(conversation));

        assertEquals(Agent.MAX_ITERATIONS, client.requestCount());
        assertTrue(events.stream().anyMatch(event -> event instanceof AgentEvent.Notice notice
                && notice.message().contains("最大迭代")));
        assertEquals(CompletionReason.MAX_ITERATIONS, done(events).reason());
        assertEquals(Message.Role.ASSISTANT, conversation.lastRole().orElseThrow());
    }

    @Test
    void stopsAfterConsecutiveUnknownToolOnlyRoundsAndResetsForKnownTools() throws Exception {
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage("调用未知工具");
        ScriptedClient unknownClient = new ScriptedClient(List.of());
        unknownClient.repeat(List.of(
                new StreamEvent.ToolCallComplete(new ToolCall("missing", "missing", "{}")),
                new StreamEvent.StreamEnd("tool_calls", 1)));

        List<AgentEvent> unknownEvents = collect(new Agent(unknownClient, registry(new AtomicInteger(), true))
                .run(conversation, Mode.BYPASS, new CancellationToken()));

        assertEquals(Agent.MAX_UNKNOWN_TOOL_RUNS, unknownClient.requestCount());
        assertEquals(CompletionReason.UNKNOWN_TOOLS, done(unknownEvents).reason());

        ConversationManager resetConversation = new ConversationManager();
        resetConversation.addUserMessage("先错再对");
        ScriptedClient resetClient = new ScriptedClient(List.of(
                toolRound("missing-1", "missing"),
                toolRound("known", "read"),
                toolRound("missing-2", "missing"),
                List.of(new StreamEvent.TextDelta("完成"), new StreamEvent.StreamEnd("stop", 1))));
        List<AgentEvent> resetEvents = collect(new Agent(resetClient, registry(new AtomicInteger(), true))
                .run(resetConversation, Mode.BYPASS, new CancellationToken()));

        assertEquals(CompletionReason.NATURAL, done(resetEvents).reason());
        assertEquals(4, resetClient.requestCount());
    }

    @Test
    void executesReadOnlyToolsInParallelThenSerializesSideEffects() throws Exception {
        AtomicInteger runningReads = new AtomicInteger();
        AtomicInteger maxReads = new AtomicInteger();
        AtomicLong latestReadEnd = new AtomicLong();
        AtomicLong writeStarted = new AtomicLong();
        ToolRegistry registry = new ToolRegistry();
        registry.register(delayingTool("read-one", true, runningReads, maxReads, latestReadEnd, writeStarted));
        registry.register(delayingTool("read-two", true, runningReads, maxReads, latestReadEnd, writeStarted));
        registry.register(delayingTool("write", false, runningReads, maxReads, latestReadEnd, writeStarted));
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage("并发读取后写入");
        ScriptedClient client = new ScriptedClient(List.of(
                List.of(
                        new StreamEvent.ToolCallComplete(new ToolCall("one", "read-one", "{}")),
                        new StreamEvent.ToolCallComplete(new ToolCall("two", "read-two", "{}")),
                        new StreamEvent.ToolCallComplete(new ToolCall("three", "write", "{}")),
                        new StreamEvent.StreamEnd("tool_calls", 1)),
                List.of(new StreamEvent.TextDelta("完成"), new StreamEvent.StreamEnd("stop", 1))));

        collect(new Agent(client, registry).run(conversation, Mode.BYPASS, new CancellationToken()));

        assertTrue(maxReads.get() >= 2);
        assertTrue(writeStarted.get() >= latestReadEnd.get());
        assertEquals(List.of("one", "two", "three"), conversation.getMessages().get(2).toolResults().stream()
                .map(result -> result.toolCallId())
                .toList());
    }

    @Test
    void cancellationPairsToolResultsAndEndsTheLoop() throws Exception {
        CountDownLatch toolStarted = new CountDownLatch(1);
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool() {
            @Override
            public String name() {
                return "block";
            }

            @Override
            public String description() {
                return "阻塞测试工具";
            }

            @Override
            public Map<String, Object> schema() {
                return Map.of("type", "object");
            }

            @Override
            public boolean readOnly() {
                return false;
            }

            @Override
            public ToolExecutionResult execute(JsonNode arguments) {
                toolStarted.countDown();
                try {
                    Thread.sleep(TimeUnit.SECONDS.toMillis(10));
                    return ToolExecutionResult.ok("不应完成");
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    return ToolExecutionResult.error("已中断");
                }
            }
        });
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage("取消工具");
        ScriptedClient client = new ScriptedClient(List.of(
                toolRound("block-call", "block")));
        CancellationToken cancellation = new CancellationToken();
        BlockingQueue<AgentEvent> queue = new Agent(client, registry)
                .run(conversation, Mode.BYPASS, cancellation);

        assertTrue(toolStarted.await(2, TimeUnit.SECONDS));
        cancellation.cancel();
        List<AgentEvent> events = collect(queue);

        assertEquals(CompletionReason.CANCELLED, done(events).reason());
        assertEquals(Message.Role.ASSISTANT, conversation.getMessages().get(1).role());
        assertEquals(Message.Role.TOOL, conversation.getMessages().get(2).role());
        assertEquals(Message.Role.ASSISTANT, conversation.lastRole().orElseThrow());
        assertTrue(conversation.getMessages().get(2).toolResults().getFirst().isError());
    }

    @Test
    void planModeOnlyInjectsReadOnlyToolsAndThePlanSupplement() throws Exception {
        AtomicInteger executions = new AtomicInteger();
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage("先给出计划");
        ScriptedClient client = new ScriptedClient(List.of(
                List.of(new StreamEvent.TextDelta("计划如下。"), new StreamEvent.StreamEnd("stop", 1))));

        collect(new Agent(client, registry(executions, true))
                .run(conversation, Mode.PLAN, new CancellationToken()));

        assertEquals(List.of("read"), client.lastDefinitions().stream().map(ToolDefinition::name).toList());
        assertTrue(client.lastSystemSuffix().contains("计划模式"));
        assertEquals(0, executions.get());
    }

    @Test
    void planModeRepeatsTheFullDirectiveOnTheSixthModelRequest() throws Exception {
        AtomicInteger executions = new AtomicInteger();
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage("调查后给出计划");
        List<List<StreamEvent>> rounds = new ArrayList<>();
        for (int index = 0; index < 6; index++) {
            rounds.add(toolRound("read-" + index, "read"));
        }
        rounds.add(List.of(new StreamEvent.TextDelta("计划完成"), new StreamEvent.StreamEnd("stop", 1)));
        ScriptedClient client = new ScriptedClient(rounds);
        PromptSession promptSession = new PromptSession();
        promptSession.enterPlanMode();

        collect(new Agent(client, registry(executions, true), promptSession)
                .run(conversation, Mode.PLAN, new CancellationToken()));

        List<String> supplements = client.systemSupplements().stream()
                .map(messages -> messages.getFirst())
                .toList();
        assertEquals(7, supplements.size());
        assertTrue(supplements.get(0).contains("当前处于计划模式"));
        assertTrue(supplements.get(1).contains("仍处于计划模式"));
        assertTrue(supplements.get(5).contains("当前处于计划模式"));
        assertTrue(supplements.get(6).contains("仍处于计划模式"));
        assertEquals(6, executions.get());
    }

    @Test
    void reportsStreamErrorsWithoutCrashingTheConversation() throws Exception {
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage("出错");
        ScriptedClient client = new ScriptedClient(List.of(
                List.of(new StreamEvent.Error("网络失败"))));

        List<AgentEvent> events = collect(new Agent(client, registry(new AtomicInteger(), true)).run(conversation));

        assertTrue(events.stream().anyMatch(event -> event instanceof AgentEvent.Failed failed
                && failed.message().contains("网络失败")));
        assertEquals(CompletionReason.STREAM_ERROR, done(events).reason());
        assertEquals(Message.Role.ASSISTANT, conversation.lastRole().orElseThrow());
    }

    @Test
    void compactsAndRetriesOnceWhenTheProviderRejectsAnOverlongPrompt() throws Exception {
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage("请继续处理上下文");
        ScriptedClient client = new ScriptedClient(List.of(
                List.of(new StreamEvent.Error("prompt_too_long")),
                List.of(
                        new StreamEvent.TextDelta(compactSummary()),
                        new StreamEvent.StreamEnd("stop", 1)),
                List.of(
                        new StreamEvent.TextDelta("重试成功"),
                        new StreamEvent.StreamEnd("stop", 1))));

        List<AgentEvent> events = collect(new Agent(client, registry(new AtomicInteger(), true)).run(conversation));

        assertEquals(3, client.requestCount());
        assertTrue(events.stream().anyMatch(event -> event instanceof CompactEvent compact
                && compact.phase() == CompactEvent.Phase.BEFORE_EMERGENCY));
        assertTrue(events.stream().anyMatch(event -> event instanceof CompactEvent compact
                && compact.phase() == CompactEvent.Phase.AFTER_EMERGENCY
                && compact.error() == null));
        assertEquals(CompletionReason.NATURAL, done(events).reason());
        assertEquals("重试成功", conversation.getMessages().getLast().content());
    }

    @Test
    void exposesPublicDecisionsWithoutForwardingPrivateThinking() throws Exception {
        AtomicInteger executions = new AtomicInteger();
        AtomicReference<SessionContext> executedSession = new AtomicReference<>();
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool() {
            @Override
            public String name() {
                return "read";
            }

            @Override
            public String description() {
                return "测试读取工具";
            }

            @Override
            public Map<String, Object> schema() {
                return Map.of("type", "object");
            }

            @Override
            public boolean readOnly() {
                return true;
            }

            @Override
            public ToolExecutionResult execute(JsonNode arguments) {
                executions.incrementAndGet();
                executedSession.set(ToolContext.current().session().orElse(null));
                return ToolExecutionResult.ok("测试工具结果");
            }
        });
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage("先读取再回答");
        ScriptedClient client = new ScriptedClient(List.of(
                List.of(
                        new StreamEvent.ThinkingDelta("PRIVATE_THINKING_SHOULD_NOT_LEAK"),
                        new StreamEvent.ToolCallComplete(new ToolCall("read-1", "read", "{}")),
                        new StreamEvent.StreamEnd("tool_calls", 1)),
                List.of(new StreamEvent.TextDelta("完成"), new StreamEvent.StreamEnd("stop", 1))));
        SessionRuntime runtime = SessionRuntime.create(temporaryDirectory, 128_000);
        Agent agent = new Agent(
                client,
                registry,
                new PromptSession(),
                PermissionEngine.create(temporaryDirectory),
                runtime);
        agent.setToolContext(ToolContext.root().withCwd(temporaryDirectory));

        List<AgentEvent> events = collect(agent.run(conversation));

        assertEquals(1, executions.get());
        assertEquals(
                List.of(AgentEvent.DecisionKind.TOOL_CALLS, AgentEvent.DecisionKind.FINAL_RESPONSE),
                events.stream()
                        .filter(AgentEvent.Decision.class::isInstance)
                        .map(AgentEvent.Decision.class::cast)
                        .map(AgentEvent.Decision::kind)
                        .toList());
        AgentEvent.Decision toolDecision = events.stream()
                .filter(AgentEvent.Decision.class::isInstance)
                .map(AgentEvent.Decision.class::cast)
                .findFirst()
                .orElseThrow();
        assertEquals(List.of("read"), toolDecision.toolNames());
        assertFalse(events.toString().contains("PRIVATE_THINKING_SHOULD_NOT_LEAK"));
        assertFalse(conversation.getMessages().toString().contains("PRIVATE_THINKING_SHOULD_NOT_LEAK"));
        assertEquals(runtime.session(), executedSession.get());
    }

    @Test
    void combinesWeatherAndTodoBeforeReturningTheFinalReply() throws Exception {
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage("查天气并记待办");
        ScriptedClient client = new ScriptedClient(List.of(
                List.of(
                        new StreamEvent.ToolCallComplete(new ToolCall("weather-1", "weather", "{\"city\":\"北京\"}")),
                        new StreamEvent.ToolCallComplete(new ToolCall(
                                "todo-1",
                                "todo",
                                "{\"action\":\"add\",\"content\":\"明天带伞\"}")),
                        new StreamEvent.StreamEnd("tool_calls", 1)),
                List.of(new StreamEvent.TextDelta("北京有雨，已记下带伞待办。"), new StreamEvent.StreamEnd("stop", 1))));
        SessionRuntime runtime = SessionRuntime.create(temporaryDirectory, 128_000);
        ToolRegistry registry = new ToolRegistry();
        registry.register(fixedTool("weather", true, "{\"condition\":\"小雨\"}"));
        registry.register(fixedTool("todo", false, "{\"todo\":{\"content\":\"明天带伞\"}}"));
        Agent agent = new Agent(
                client,
                registry,
                new PromptSession(),
                PermissionEngine.create(temporaryDirectory),
                runtime);
        agent.setToolContext(ToolContext.root().withCwd(temporaryDirectory));

        List<AgentEvent> events = collect(agent.run(conversation, Mode.BYPASS, new CancellationToken()));

        assertEquals(2, conversation.getMessages().get(2).toolResults().size());
        assertTrue(conversation.getMessages().get(2).toolResults().get(0).content().contains("小雨"));
        assertTrue(conversation.getMessages().get(2).toolResults().get(1).content().contains("明天带伞"));
        assertEquals("北京有雨，已记下带伞待办。", conversation.getMessages().getLast().content());
        assertTrue(events.stream()
                .filter(AgentEvent.Decision.class::isInstance)
                .map(AgentEvent.Decision.class::cast)
                .anyMatch(decision -> decision.toolNames().equals(List.of("weather", "todo"))));
    }

    @Test
    void feedsCalculatorResultBackBeforeReturningTheFinalReply() throws Exception {
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage("计算 (12 + 3) * 4");
        ScriptedClient client = new ScriptedClient(List.of(
                List.of(
                        new StreamEvent.ToolCallComplete(new ToolCall(
                                "calculator-1",
                                "calculator",
                                "{\"expression\":\"(12 + 3) * 4\"}")),
                        new StreamEvent.StreamEnd("tool_calls", 1)),
                List.of(new StreamEvent.TextDelta("结果是 60。"), new StreamEvent.StreamEnd("stop", 1))));
        SessionRuntime runtime = SessionRuntime.create(temporaryDirectory, 128_000);
        Agent agent = new Agent(
                client,
                ToolRegistry.createDefault(),
                new PromptSession(),
                PermissionEngine.create(temporaryDirectory),
                runtime);

        List<AgentEvent> events = collect(agent.run(conversation, Mode.BYPASS, new CancellationToken()));

        assertEquals("60", conversation.getMessages().get(2).toolResults().getFirst().content());
        assertEquals("结果是 60。", conversation.getMessages().getLast().content());
        assertTrue(events.stream()
                .filter(AgentEvent.Decision.class::isInstance)
                .map(AgentEvent.Decision.class::cast)
                .anyMatch(decision -> decision.toolNames().equals(List.of("calculator"))));
    }

    @Test
    void triggersAsyncMemoryUpdateForExplicitMemoryRequests() throws Exception {
        CountDownLatch updated = new CountDownLatch(1);
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage("记住：这个项目使用 Java 21");
        ScriptedClient client = new ScriptedClient(List.of(
                List.of(new StreamEvent.TextDelta("好的，我会记住。"), new StreamEvent.StreamEnd("stop", 1)),
                List.of(
                        new StreamEvent.TextDelta("""
                                [{"action":"create","level":"project","type":"project_knowledge",
                                "title":"技术栈","slug":"java_21","content":"项目使用 Java 21。"}]
                                """),
                        new StreamEvent.StreamEnd("stop", 1))));
        Path projectMemory = temporaryDirectory.resolve("project-memory");
        Manager memory = new Manager(
                projectMemory,
                temporaryDirectory.resolve("user-memory"),
                client,
                "test",
                ignored -> updated.countDown());
        SessionRuntime runtime = SessionRuntime.create(temporaryDirectory, 200_000);
        Agent agent = new Agent(
                client,
                registry(new AtomicInteger(), true),
                new PromptSession(),
                PermissionEngine.create(temporaryDirectory),
                runtime,
                memory);

        collect(agent.run(conversation));

        assertTrue(updated.await(3, TimeUnit.SECONDS));
        assertEquals(List.of(), client.lastDefinitions());
        assertTrue(Files.isRegularFile(projectMemory.resolve("project_knowledge_java_21.md")));
    }

    @Test
    void blocksPreToolUseBeforePermissionAndFeedsTheReasonBackToTheModel() throws Exception {
        AtomicInteger executions = new AtomicInteger();
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage("尝试调用工具");
        ScriptedClient client = new ScriptedClient(List.of(
                List.of(
                        new StreamEvent.ToolCallComplete(new ToolCall("call-1", "read", "{}")),
                        new StreamEvent.StreamEnd("tool_calls", 1)),
                List.of(new StreamEvent.TextDelta("已调整"), new StreamEvent.StreamEnd("stop", 1))));
        HookRule block = new HookRule(
                "block-read",
                Event.PRE_TOOL_USE,
                null,
                new Action.Shell(blockCommand()),
                false,
                false,
                Duration.ofSeconds(2),
                "test");
        Agent agent = new Agent(
                client,
                registry(executions, true),
                new PromptSession(),
                PermissionEngine.create(temporaryDirectory),
                SessionRuntime.create(temporaryDirectory, 128_000),
                null,
                new CancellationToken(),
                new HookEngine(List.of(block), List.of(), new HookExecutor()));

        collect(agent.run(conversation));

        assertEquals(0, executions.get());
        assertTrue(conversation.getMessages().get(2).toolResults().getFirst().isError());
        assertTrue(conversation.getMessages().get(2).toolResults().getFirst().content().contains("[hook block-read]"));
    }

    @Test
    void injectsPreUserMessagePromptIntoTheNextRequestOnly() throws Exception {
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage("你好");
        ScriptedClient client = new ScriptedClient(List.of(
                List.of(new StreamEvent.TextDelta("你好"), new StreamEvent.StreamEnd("stop", 1))));
        HookRule prompt = new HookRule(
                "zh-cn",
                Event.PRE_USER_MESSAGE,
                null,
                new Action.Prompt("请使用 zh-CN 回复"),
                true,
                false,
                Duration.ofSeconds(1),
                "test");
        Agent agent = new Agent(
                client,
                registry(new AtomicInteger(), true),
                new PromptSession(),
                PermissionEngine.create(temporaryDirectory),
                SessionRuntime.create(temporaryDirectory, 128_000),
                null,
                new CancellationToken(),
                new HookEngine(List.of(prompt), List.of(), new HookExecutor()));

        collect(agent.run(conversation));

        assertTrue(client.lastSystemSuffix().contains("请使用 zh-CN 回复"));
    }

    private static String compactSummary() {
        return """
                <analysis>草稿</analysis>
                <summary>
                1. 主要请求和意图
                2. 关键技术概念
                3. 文件和代码段
                4. 错误和修复
                5. 问题解决过程
                6. 用户消息原文
                7. 待办任务
                8. 当前工作
                9. 可能的下一步
                </summary>
                """;
    }

    private static List<StreamEvent> toolRound(String id, String name) {
        return List.of(
                new StreamEvent.ToolCallComplete(new ToolCall(id, name, "{}")),
                new StreamEvent.StreamEnd("tool_calls", 1));
    }

    private static ToolRegistry registry(AtomicInteger executions, boolean readOnly) {
        ToolRegistry registry = new ToolRegistry();
        registry.register(new Tool() {
            @Override
            public String name() {
                return "read";
            }

            @Override
            public String description() {
                return "测试读取工具";
            }

            @Override
            public Map<String, Object> schema() {
                return Map.of("type", "object");
            }

            @Override
            public boolean readOnly() {
                return readOnly;
            }

            @Override
            public ToolExecutionResult execute(JsonNode arguments) {
                executions.incrementAndGet();
                return ToolExecutionResult.ok("测试工具结果");
            }
        });
        return registry;
    }

    private static Tool fixedTool(String name, boolean readOnly, String content) {
        return new Tool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public String description() {
                return "固定测试工具";
            }

            @Override
            public Map<String, Object> schema() {
                return Map.of("type", "object");
            }

            @Override
            public boolean readOnly() {
                return readOnly;
            }

            @Override
            public ToolExecutionResult execute(JsonNode arguments) {
                return ToolExecutionResult.ok(content);
            }
        };
    }

    private static String blockCommand() {
        return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win")
                ? "echo blocked 1>&2 & exit /b 2"
                : "echo blocked >&2; exit 2";
    }

    private static Tool delayingTool(
            String name,
            boolean readOnly,
            AtomicInteger runningReads,
            AtomicInteger maxReads,
            AtomicLong latestReadEnd,
            AtomicLong writeStarted) {
        return new Tool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public String description() {
                return name;
            }

            @Override
            public Map<String, Object> schema() {
                return Map.of("type", "object");
            }

            @Override
            public boolean readOnly() {
                return readOnly;
            }

            @Override
            public ToolExecutionResult execute(JsonNode arguments) {
                if (!readOnly) {
                    writeStarted.set(System.nanoTime());
                    return ToolExecutionResult.ok(name);
                }
                int running = runningReads.incrementAndGet();
                maxReads.accumulateAndGet(running, Math::max);
                try {
                    Thread.sleep(200);
                    return ToolExecutionResult.ok(name);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    return ToolExecutionResult.error("已取消");
                } finally {
                    latestReadEnd.accumulateAndGet(System.nanoTime(), Math::max);
                    runningReads.decrementAndGet();
                }
            }
        };
    }

    private static List<AgentEvent> collect(BlockingQueue<AgentEvent> queue) throws Exception {
        List<AgentEvent> events = new ArrayList<>();
        while (true) {
            AgentEvent event = queue.poll(5, TimeUnit.SECONDS);
            assertTrue(event != null, "Agent 未在超时时间内结束");
            events.add(event);
            if (event instanceof AgentEvent.Done) {
                return events;
            }
        }
    }

    private static AgentEvent.Done done(List<AgentEvent> events) {
        return events.stream()
                .filter(AgentEvent.Done.class::isInstance)
                .map(AgentEvent.Done.class::cast)
                .findFirst()
                .orElseThrow();
    }

    private static final class ScriptedClient implements LlmClient {
        private final List<List<StreamEvent>> scripts;
        private final AtomicInteger requests = new AtomicInteger();
        private volatile List<StreamEvent> repeating;
        private volatile List<ToolDefinition> lastDefinitions = List.of();
        private volatile List<String> lastSystemSupplements = List.of();
        private final List<List<String>> systemSupplements = new java.util.concurrent.CopyOnWriteArrayList<>();

        private ScriptedClient(List<List<StreamEvent>> scripts) {
            this.scripts = scripts;
        }

        void repeat(List<StreamEvent> events) {
            repeating = events;
        }

        int requestCount() {
            return requests.get();
        }

        List<ToolDefinition> lastDefinitions() {
            return lastDefinitions;
        }

        String lastSystemSuffix() {
            return String.join("\n", lastSystemSupplements);
        }

        List<List<String>> systemSupplements() {
            return List.copyOf(systemSupplements);
        }

        @Override
        public BlockingQueue<StreamEvent> stream(
                ConversationManager conversation,
                List<ToolDefinition> tools,
                List<String> systemSupplements,
                CancellationToken cancellation) {
            lastDefinitions = List.copyOf(tools);
            lastSystemSupplements = List.copyOf(systemSupplements);
            this.systemSupplements.add(lastSystemSupplements);
            int request = requests.getAndIncrement();
            List<StreamEvent> events = request < scripts.size() ? scripts.get(request) : repeating;
            BlockingQueue<StreamEvent> queue = new LinkedBlockingQueue<>();
            if (events == null) {
                queue.offer(new StreamEvent.Error("测试脚本耗尽"));
            } else {
                events.forEach(queue::offer);
            }
            return queue;
        }
    }
}
