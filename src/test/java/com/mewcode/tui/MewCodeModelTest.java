package com.mewcode.tui;

import com.mewcode.agent.AgentEvent;
import com.mewcode.agent.ApprovalRequest;
import com.mewcode.agent.SessionRuntime;
import com.mewcode.compact.state.SessionContext;
import com.mewcode.config.ProviderConfig;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.hook.Action;
import com.mewcode.hook.AtomCondition;
import com.mewcode.hook.CombineMode;
import com.mewcode.hook.Condition;
import com.mewcode.hook.Event;
import com.mewcode.hook.HookEngine;
import com.mewcode.hook.HookExecutor;
import com.mewcode.hook.HookRule;
import com.mewcode.permission.RegexMatcher;
import com.mewcode.llm.Usage;
import com.mewcode.memory.Manager;
import com.mewcode.memory.Store;
import com.mewcode.memory.UpdateAction;
import com.mewcode.permission.Mode;
import com.mewcode.permission.Outcome;
import com.mewcode.permission.PermissionEngine;
import com.mewcode.tui.tea.AgentEventMessage;
import com.mewcode.tui.tea.Command;
import com.mewcode.tui.tea.Key;
import com.mewcode.tui.tea.KeyPressMessage;
import com.mewcode.tui.tea.SkillMatchMessage;
import com.mewcode.tui.tea.UpdateResult;
import com.mewcode.tui.tea.WindowSizeMessage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.Optional;
import java.util.concurrent.ArrayBlockingQueue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MewCodeModelTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void commitsBannerDuringInitWithoutRepeatingItInTheDynamicView() {
        MewCodeModel model = model();

        String startup = printedText(model.init());
        String firstView = model.view();
        String secondView = model.view();

        assertTrue(startup.contains("MewCode 0.1.0"));
        assertTrue(startup.contains("Ready. 输入 /help 查看可用命令。"));
        assertFalse(firstView.contains("MewCode 0.1.0"));
        assertFalse(firstView.contains("Ready. 输入 /help 查看可用命令。"));
        assertFalse(secondView.contains("MewCode 0.1.0"));
    }

    @Test
    void keepsOnlyRowsVisibleInStreamingViewport() {
        String visible = MewCodeModel.visibleTail("one\ntwo\nthree\nfour", 2, 20);

        assertEquals("three\nfour", visible);
    }

    @Test
    void wrapsWideCharactersUsingTerminalColumnWidth() {
        String visible = MewCodeModel.visibleTail("中文测试", 2, 4);

        assertEquals("中文\n测试", visible);
    }

    @Test
    void rendersCacheMetricsOnlyWhenTheProviderReportedThem() {
        assertEquals(
                "↑1.2k ↓34 tok  cache r800 c50",
                MewCodeModel.usageSummary(new Usage(
                        1_200,
                        34,
                        OptionalLong.of(800),
                        OptionalLong.of(50))));
        assertEquals("↑12 ↓3 tok", MewCodeModel.usageSummary(new Usage(12, 3)));
    }

    @Test
    void cyclesPermissionModesAndUsesTheModeInTheStatusBar() {
        MewCodeModel model = model();

        model.update(new KeyPressMessage(Key.REVERSE_TAB, ""));
        assertEquals(Mode.ACCEPT_EDITS, model.modeForTest());
        model.update(new KeyPressMessage(Key.REVERSE_TAB, ""));
        assertEquals(Mode.PLAN, model.modeForTest());
        model.update(new KeyPressMessage(Key.REVERSE_TAB, ""));
        assertEquals(Mode.BYPASS, model.modeForTest());
        model.update(new KeyPressMessage(Key.REVERSE_TAB, ""));
        assertEquals(Mode.DEFAULT, model.modeForTest());

        assertTrue(model.view().contains("DEFAULT"));
        assertFalse(model.view().contains("test-provider"));
    }

    @Test
    void approvalMenuSupportsCursorAndNumericSelection() {
        MewCodeModel model = model();
        ArrayBlockingQueue<Outcome> respond = new ArrayBlockingQueue<>(1);
        ApprovalRequest request = new ApprovalRequest("write_file", "demo.txt", "需要确认", respond);

        model.update(new AgentEventMessage(new AgentEvent.Approval(request)));
        assertEquals(AppState.APPROVING, model.stateForTest());
        model.update(new KeyPressMessage(Key.DOWN, ""));
        model.update(new KeyPressMessage(Key.ENTER, ""));
        assertEquals(Outcome.ALLOW_FOREVER, respond.poll());
        assertEquals(AppState.STREAMING, model.stateForTest());

        ArrayBlockingQueue<Outcome> numericRespond = new ArrayBlockingQueue<>(1);
        model.update(new AgentEventMessage(new AgentEvent.Approval(
                new ApprovalRequest("write_file", "demo.txt", "需要确认", numericRespond))));
        model.update(new KeyPressMessage(Key.TEXT, "3"));
        assertEquals(Outcome.DENY_ONCE, numericRespond.poll());
    }

    @Test
    void routesSlashCommandsWithoutWritingThemIntoTheConversation() {
        MewCodeModel model = model();

        submit(model, "/unknown");
        UpdateResult unknown = model.update(new KeyPressMessage(Key.ENTER, ""));
        assertTrue(unknown.command() instanceof Command.PrintLine);
        assertEquals(0, model.conversationSizeForTest());

        submit(model, "/compact");
        UpdateResult compact = model.update(new KeyPressMessage(Key.ENTER, ""));
        assertTrue(containsCommand(compact.command(), Command.Run.class));
        assertEquals(0, model.conversationSizeForTest());
    }

    @Test
    void commitsEachConversationEventExactlyOnce() {
        MewCodeModel model = model();

        submit(model, "USER_UNIQUE");
        UpdateResult user = model.update(new KeyPressMessage(Key.ENTER, ""));
        assertEquals(1, occurrences(printedText(user.command()), "USER_UNIQUE"));

        model.update(new AgentEventMessage(new AgentEvent.Text("PREAMBLE_UNIQUE")));
        UpdateResult toolStarted = model.update(new AgentEventMessage(
                new AgentEvent.ToolStarted("read_file", "build.gradle.kts")));
        assertEquals(1, occurrences(printedText(toolStarted.command()), "PREAMBLE_UNIQUE"));

        UpdateResult toolFinished = model.update(new AgentEventMessage(
                new AgentEvent.ToolFinished("read_file", "build.gradle.kts", "TOOL_RESULT_UNIQUE", false)));
        assertEquals(1, occurrences(printedText(toolFinished.command()), "read_file"));
        assertEquals(1, occurrences(printedText(toolFinished.command()), "TOOL_RESULT_UNIQUE"));

        model.update(new AgentEventMessage(new AgentEvent.Text("FINAL_")));
        model.update(new AgentEventMessage(new AgentEvent.Text("ANSWER_UNIQUE")));
        UpdateResult done = model.update(new AgentEventMessage(new AgentEvent.Done(123)));
        assertEquals(1, occurrences(printedText(done.command()), "FINAL_ANSWER_UNIQUE"));
        assertEquals("", model.dumpHistory());
    }

    @Test
    void clearsIntoANewPersistedSessionWithoutDeletingThePreviousOne() throws Exception {
        SessionRuntime runtime = SessionRuntime.create(temporaryDirectory, 128_000);
        Path oldDirectory = runtime.session().sessionDirectory();
        try (com.mewcode.session.Writer writer = com.mewcode.session.Writer.create(oldDirectory)) {
            MewCodeModel model = new MewCodeModel(
                    java.util.List.of(provider()),
                    com.mewcode.tool.ToolRegistry.createDefault(),
                    PermissionEngine.create(temporaryDirectory),
                    runtime,
                    writer,
                    null,
                    "",
                    "",
                    temporaryDirectory);

            submit(model, "/clear");
            UpdateResult result = model.update(new KeyPressMessage(Key.ENTER, ""));

            assertTrue(Files.isDirectory(oldDirectory));
            assertFalse(runtime.session().sessionDirectory().equals(oldDirectory));
            assertEquals(0, model.conversationSizeForTest());
            assertTrue(printedText(result.command()).contains("已结束当前会话"));
        }
    }

    @Test
    void completesCommandsAndAllowsLocalQueriesWhileBusy() {
        MewCodeModel model = model();

        submit(model, "/");
        assertTrue(model.view().contains("/clear"));
        submit(model, "s");
        assertTrue(model.view().contains("/session"));
        UpdateResult completed = model.update(new KeyPressMessage(Key.TAB, ""));
        assertEquals("", model.inputForTest());
        assertTrue(printedText(completed.command()).contains("Session:"));

        ArrayBlockingQueue<Outcome> respond = new ArrayBlockingQueue<>(1);
        model.update(new AgentEventMessage(new AgentEvent.Approval(
                new ApprovalRequest("write_file", "demo.txt", "需要确认", respond))));
        submit(model, "/status");
        UpdateResult status = model.update(new KeyPressMessage(Key.ENTER, ""));
        assertTrue(printedText(status.command()).contains("Mode:"));

        submit(model, "/plan");
        UpdateResult rejected = model.update(new KeyPressMessage(Key.ENTER, ""));
        assertTrue(printedText(rejected.command()).contains("请等待当前任务完成"));

        submit(model, "/exit");
        UpdateResult exit = model.update(new KeyPressMessage(Key.ENTER, ""));
        assertTrue(containsCommand(exit.command(), Command.Quit.class));
    }

    @Test
    void movesTheInputCursorAndEditsAtItsCurrentPosition() {
        MewCodeModel model = model();
        submit(model, "abc");

        model.update(new KeyPressMessage(Key.LEFT, ""));
        model.update(new KeyPressMessage(Key.LEFT, ""));
        model.update(new KeyPressMessage(Key.TEXT, "X"));

        assertEquals("aXbc", model.inputForTest());
        assertEquals(2, model.inputCursorIndexForTest());

        model.update(new KeyPressMessage(Key.RIGHT, ""));
        model.update(new KeyPressMessage(Key.BACKSPACE, ""));

        assertEquals("aXc", model.inputForTest());
        assertEquals(2, model.inputCursorIndexForTest());
    }

    @Test
    void listsMemoryFilesWithoutWritingThemIntoTheConversation() throws Exception {
        Path projectMemory = temporaryDirectory.resolve(".mewcode").resolve("memory");
        Path userMemory = temporaryDirectory.resolve("user-memory");
        Store projectStore = new Store(projectMemory);
        Store userStore = new Store(userMemory);
        projectStore.apply(java.util.List.of(createMemory(
                "project",
                "project_knowledge",
                "项目规则",
                "project_rule",
                "项目使用 Java 21。")));
        userStore.apply(java.util.List.of(createMemory(
                "user",
                "user_preference",
                "用户偏好",
                "user_preference",
                "用户偏好简洁回答。")));
        MewCodeModel model = memoryModel(new Manager(projectMemory, userMemory));

        submit(model, "/memory");
        UpdateResult result = model.update(new KeyPressMessage(Key.ENTER, ""));

        assertEquals(AppState.CHAT, model.stateForTest());
        assertEquals(0, model.conversationSizeForTest());
        String printed = printedText(result.command());
        assertTrue(printed.contains("project_knowledge_project_rule.md"));
        assertTrue(printed.contains("user_preference_user_preference.md"));
        assertTrue(Files.exists(userMemory.resolve("user_preference_user_preference.md")));
    }

    @Test
    void showsAnEmptyMemoryMessage() throws Exception {
        MewCodeModel model = memoryModel(new Manager(
                temporaryDirectory.resolve(".mewcode").resolve("memory"),
                temporaryDirectory.resolve("user-memory")));

        submit(model, "/memory");
        UpdateResult result = model.update(new KeyPressMessage(Key.ENTER, ""));

        assertEquals(AppState.CHAT, model.stateForTest());
        assertTrue(printedText(result.command()).contains("无已加载的记忆文件"));
        assertEquals("", model.inputForTest());
    }

    @Test
    void loadsProjectSkillsListsThemAndDispatchesArguments() throws Exception {
        Path skillDirectory = temporaryDirectory.resolve(".mewcode").resolve("skills").resolve("demo");
        Files.createDirectories(skillDirectory);
        Files.writeString(skillDirectory.resolve("SKILL.md"), """
                ---
                name: demo
                description: demo skill
                ---
                请严格检查 $ARGUMENTS。
                """);
        MewCodeModel model = new MewCodeModel(
                java.util.List.of(provider()),
                com.mewcode.tool.ToolRegistry.createDefault(),
                PermissionEngine.create(temporaryDirectory),
                SessionRuntime.create(temporaryDirectory, 128_000),
                null,
                null,
                "",
                "",
                temporaryDirectory);

        submit(model, "/skills");
        UpdateResult listed = model.update(new KeyPressMessage(Key.ENTER, ""));
        assertTrue(printedText(listed.command()).contains("demo"));

        submit(model, "/help");
        UpdateResult help = model.update(new KeyPressMessage(Key.ENTER, ""));
        assertTrue(printedText(help.command()).contains("/demo"));

        submit(model, "/demo hello");
        UpdateResult invoked = model.update(new KeyPressMessage(Key.ENTER, ""));
        assertEquals(AppState.STREAMING, model.stateForTest());
        assertTrue(printedText(invoked.command()).contains("skill(demo) Successfully loaded skill"));
        assertEquals(
                java.util.List.of("请严格检查 $ARGUMENTS。\n", "hello"),
                model.conversationMessagesForTest().stream()
                        .map(com.mewcode.conversation.Message::content)
                        .toList());
    }

    @Test
    void automaticallyLoadsMatchedSkillsOnlyForTheCurrentTask() throws Exception {
        writeSkill("frontend-design", "前端页面设计", "为网站和电商页面设计界面。", "前端正文唯一标记");
        writeSkill("java-review", "Java 审查", "审查 Java 服务端修改。", "Java 正文唯一标记");
        MewCodeModel model = new MewCodeModel(
                java.util.List.of(provider()),
                com.mewcode.tool.ToolRegistry.createDefault(),
                PermissionEngine.create(temporaryDirectory),
                SessionRuntime.create(temporaryDirectory, 128_000),
                null,
                null,
                "",
                "",
                temporaryDirectory);

        submit(model, "开发电商首页");
        UpdateResult submitted = model.update(new KeyPressMessage(Key.ENTER, ""));
        assertEquals(AppState.SKILL_MATCHING, model.stateForTest());
        assertTrue(containsCommand(submitted.command(), Command.Run.class));
        assertEquals(List.of("开发电商首页"),
                model.conversationMessagesForTest().stream()
                        .map(com.mewcode.conversation.Message::content)
                        .toList());

        UpdateResult matched = model.update(new SkillMatchMessage(
                model.turnCancellationForTest(),
                new com.mewcode.skill.SkillMatchResult(
                        List.of("frontend-design", "java-review"),
                        Optional.empty())));
        assertEquals(AppState.STREAMING, model.stateForTest());
        assertTrue(printedText(matched.command()).contains("自动加载 Skill：frontend-design, java-review"));
        String supplement = model.taskSupplementForTest();
        assertTrue(supplement.contains("前端正文唯一标记"), supplement);
        assertTrue(supplement.contains("Java 正文唯一标记"), supplement);
        assertEquals(List.of("开发电商首页"),
                model.conversationMessagesForTest().stream()
                        .map(com.mewcode.conversation.Message::content)
                        .toList());

        model.update(new AgentEventMessage(new AgentEvent.Done(1)));
        assertEquals(AppState.CHAT, model.stateForTest());
        assertFalse(model.taskSupplementForTest().contains("前端正文唯一标记"));
        assertFalse(model.taskSupplementForTest().contains("Java 正文唯一标记"));
    }

    @Test
    void rendersPublicDecisionWithoutChangingConversation() {
        MewCodeModel model = model();

        UpdateResult result = model.update(new AgentEventMessage(new AgentEvent.Decision(
                AgentEvent.DecisionKind.TOOL_CALLS,
                List.of("weather", "todo"))));

        assertTrue(printedText(result.command()).contains("决策：调用工具 weather、todo"));
        assertEquals(0, model.conversationSizeForTest());
    }

    @Test
    void resumesSelectedSessionWithoutSendingTheCommandToTheModel() throws Exception {
        SessionContext archived = SessionContext.create(temporaryDirectory);
        try (com.mewcode.session.Writer writer = com.mewcode.session.Writer.create(archived.sessionDirectory())) {
            writer.setModel("test-model");
            ConversationManager conversation = new ConversationManager(writer::onAppend, writer::onReplace);
            conversation.addUserMessage("独特的恢复标题");
            conversation.addAssistantToolCalls(
                    "准备读取文件",
                    List.of(new com.mewcode.llm.ToolCall(
                            "call-1",
                            "read_file",
                            "{\"path\":\"build.gradle.kts\"}")));
            conversation.addToolResults(List.of(new com.mewcode.llm.ToolResult(
                    "call-1",
                    "恢复的工具结果",
                    false)));
            conversation.addAssistantMessage("上次的回复");
        }

        SessionRuntime runtime = SessionRuntime.create(temporaryDirectory, 128_000);
        com.mewcode.session.Writer currentWriter = com.mewcode.session.Writer.create(
                runtime.session().sessionDirectory());
        MewCodeModel model = new MewCodeModel(
                java.util.List.of(provider()),
                com.mewcode.tool.ToolRegistry.createDefault(),
                PermissionEngine.create(temporaryDirectory),
                runtime,
                currentWriter,
                null,
                "",
                "",
                temporaryDirectory);

        submit(model, "/resume");
        model.update(new KeyPressMessage(Key.ENTER, ""));
        assertEquals(AppState.RESUMING, model.stateForTest());
        submit(model, "独特");
        assertTrue(model.view().contains("独特的恢复标题"));
        UpdateResult restored = model.update(new KeyPressMessage(Key.ENTER, ""));

        assertEquals(AppState.CHAT, model.stateForTest());
        assertEquals(4, model.conversationSizeForTest());
        String printed = printedText(restored.command());
        assertTrue(containsCommand(restored.command(), Command.PrintLine.class));
        int userIndex = printed.indexOf("独特的恢复标题");
        int toolIndex = printed.indexOf("read_file");
        int toolResultIndex = printed.indexOf("恢复的工具结果");
        int assistantIndex = printed.indexOf("上次的回复");
        int noticeIndex = printed.indexOf("已恢复会话");
        assertTrue(userIndex >= 0, printed);
        assertTrue(toolIndex > userIndex, printed);
        assertTrue(toolResultIndex > toolIndex, printed);
        assertTrue(assistantIndex > toolResultIndex, printed);
        assertTrue(noticeIndex > assistantIndex, printed);
        assertEquals("", model.dumpHistory());
    }

    @Test
    void keepsSelectedProviderVisibleInAShortWindow() {
        List<ProviderConfig> providers = new ArrayList<>();
        for (int index = 0; index < 15; index++) {
            providers.add(provider("provider-" + index));
        }
        MewCodeModel model = new MewCodeModel(
                providers,
                com.mewcode.tool.ToolRegistry.createDefault(),
                PermissionEngine.create(temporaryDirectory));
        model.update(new WindowSizeMessage(50, 10));

        for (int index = 0; index < 12; index++) {
            model.update(new KeyPressMessage(Key.DOWN, ""));
        }
        String view = model.view();

        assertTrue(view.contains("provider-12"));
        assertFalse(view.contains("provider-0"));
        assertTrue(anchorLine(view, model.viewportAnchorRow()).contains("❯"));
    }

    @Test
    void keepsSelectedResumeSessionVisibleInAShortWindow() {
        MewCodeModel model = model();
        List<com.mewcode.session.SessionInfo> sessions = new ArrayList<>();
        for (int index = 0; index < 15; index++) {
            sessions.add(new com.mewcode.session.SessionInfo(
                    "session-" + index,
                    "session title " + index,
                    Instant.now().minusSeconds(index),
                    "test-model",
                    100 + index,
                    temporaryDirectory.resolve("session-" + index)));
        }
        model.showResumeSessionsForTest(sessions);
        model.update(new WindowSizeMessage(50, 10));

        for (int index = 0; index < 12; index++) {
            model.update(new KeyPressMessage(Key.DOWN, ""));
        }
        String view = model.view();

        assertTrue(view.contains("session title 12"));
        assertFalse(view.contains("session title 0"));
        assertTrue(anchorLine(view, model.viewportAnchorRow()).contains("❯"));
    }

    @Test
    void keepsSelectedMemoryVisibleInAShortWindow() throws Exception {
        Path projectMemory = temporaryDirectory.resolve(".mewcode").resolve("memory");
        Path userMemory = temporaryDirectory.resolve("user-memory");
        Store projectStore = new Store(projectMemory);
        List<UpdateAction> actions = new ArrayList<>();
        for (int index = 0; index < 15; index++) {
            actions.add(createMemory(
                    "project",
                    "project_knowledge",
                    "memory title " + index,
                    "memory_" + index,
                    "memory content " + index));
        }
        projectStore.apply(actions);
        MewCodeModel model = memoryModel(new Manager(projectMemory, userMemory));
        model.openMemoryManagementForTest();
        model.update(new WindowSizeMessage(50, 10));

        for (int index = 0; index < 12; index++) {
            model.update(new KeyPressMessage(Key.DOWN, ""));
        }
        String view = model.view();

        assertTrue(anchorLine(view, model.viewportAnchorRow()).contains("❯"));
        assertTrue(view.lines().count() <= 10);
    }

    @Test
    void blocksUserPromptWithoutClearingTheInputOrWritingConversation() throws Exception {
        HookRule block = new HookRule(
                "block-delete",
                Event.USER_PROMPT_SUBMIT,
                new Condition(
                        CombineMode.ALL_OF,
                        List.of(new AtomCondition("prompt", new RegexMatcher(
                                java.util.regex.Pattern.compile("(?i)delete"),
                                "(?i)delete")))),
                new Action.Shell(blockCommand()),
                false,
                false,
                Duration.ofSeconds(2),
                "test");
        MewCodeModel model = new MewCodeModel(
                java.util.List.of(provider()),
                com.mewcode.tool.ToolRegistry.createDefault(),
                PermissionEngine.create(temporaryDirectory),
                SessionRuntime.create(temporaryDirectory, 128_000),
                null,
                null,
                "",
                "",
                temporaryDirectory,
                new HookEngine(List.of(block), List.of(), new HookExecutor()));

        submit(model, "请 delete 这个文件");
        UpdateResult result = model.update(new KeyPressMessage(Key.ENTER, ""));

        assertEquals("请 delete 这个文件", model.inputForTest());
        assertEquals(0, model.conversationSizeForTest());
        assertTrue(printedText(result.command()).contains("[hook block-delete] blocked"));
    }

    @Test
    void listsLoadedHooksThroughTheBuiltinCommand() throws Exception {
        HookRule rule = new HookRule(
                "notify",
                Event.SESSION_START,
                null,
                new Action.Prompt("hello"),
                true,
                false,
                Duration.ofSeconds(1),
                "test");
        MewCodeModel model = new MewCodeModel(
                java.util.List.of(provider()),
                com.mewcode.tool.ToolRegistry.createDefault(),
                PermissionEngine.create(temporaryDirectory),
                SessionRuntime.create(temporaryDirectory, 128_000),
                null,
                null,
                "",
                "",
                temporaryDirectory,
                new HookEngine(List.of(rule), List.of("test-hooks.yaml"), new HookExecutor()));

        submit(model, "/hooks");
        UpdateResult result = model.update(new KeyPressMessage(Key.ENTER, ""));

        assertTrue(printedText(result.command()).contains("notify  SessionStart  prompt [once]"));
        assertTrue(printedText(result.command()).contains("Loaded from: test-hooks.yaml"));
    }

    private static void submit(MewCodeModel model, String text) {
        for (int index = 0; index < text.length(); index++) {
            model.update(new KeyPressMessage(Key.TEXT, String.valueOf(text.charAt(index))));
        }
    }

    private static String blockCommand() {
        return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win")
                ? "echo blocked 1>&2 & exit /b 2"
                : "echo blocked >&2; exit 2";
    }

    private static boolean containsCommand(Command command, Class<? extends Command> type) {
        if (type.isInstance(command)) {
            return true;
        }
        if (command instanceof Command.Batch batch) {
            for (Command nested : batch.commands()) {
                if (containsCommand(nested, type)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String printedText(Command command) {
        if (command instanceof Command.PrintLine line) {
            return line.text();
        }
        if (command instanceof Command.Batch batch) {
            StringBuilder text = new StringBuilder();
            for (Command nested : batch.commands()) {
                text.append(printedText(nested));
            }
            return text.toString();
        }
        return "";
    }

    private static int occurrences(String text, String marker) {
        int count = 0;
        int offset = 0;
        while ((offset = text.indexOf(marker, offset)) >= 0) {
            count++;
            offset += marker.length();
        }
        return count;
    }

    private static String anchorLine(String view, int anchor) {
        String[] lines = view.split("\\R", -1);
        assertTrue(anchor >= 0 && anchor < lines.length);
        return lines[anchor];
    }

    private static MewCodeModel model() {
        return new MewCodeModel(
                java.util.List.of(provider()),
                com.mewcode.tool.ToolRegistry.createDefault(),
                PermissionEngine.create(Path.of("")));
    }

    private MewCodeModel memoryModel(Manager memoryManager) throws Exception {
        return new MewCodeModel(
                java.util.List.of(provider()),
                com.mewcode.tool.ToolRegistry.createDefault(),
                PermissionEngine.create(temporaryDirectory),
                SessionRuntime.create(temporaryDirectory, 128_000),
                null,
                memoryManager,
                "",
                "",
                temporaryDirectory);
    }

    private void writeSkill(String name, String description, String whenToUse, String body) throws Exception {
        Path directory = temporaryDirectory.resolve(".mewcode").resolve("skills").resolve(name);
        Files.createDirectories(directory);
        Files.writeString(directory.resolve("SKILL.md"), """
                ---
                name: %s
                description: %s
                when_to_use: %s
                tags: [test]
                ---
                %s
                """.formatted(name, description, whenToUse, body));
    }

    private static UpdateAction createMemory(
            String level,
            String type,
            String title,
            String slug,
            String content) {
        return new UpdateAction("create", level, type, title, slug, content, null);
    }

    private static ProviderConfig provider() {
        return provider("test-provider");
    }

    private static ProviderConfig provider(String name) {
        return new ProviderConfig(
                name,
                "openai",
                "http://127.0.0.1:1",
                "not-a-real-key",
                "test-model",
                false);
    }
}
