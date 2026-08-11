package com.mewcode.compact;

import com.mewcode.agent.SessionRuntime;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.conversation.Message;
import com.mewcode.llm.CancellationToken;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.StreamEvent;
import com.mewcode.llm.ToolCall;
import com.mewcode.llm.ToolDefinition;
import com.mewcode.llm.ToolResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ContextCompactorTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void offloadsLargeToolResultsAndReusesTheFrozenPreview() throws Exception {
        SessionRuntime runtime = SessionRuntime.create(temporaryDirectory, 200_000);
        String content = "x".repeat(60_000);
        Message toolMessage = new Message(
                Message.Role.TOOL,
                "",
                List.of(),
                List.of(new ToolResult("tool-1", content, false)));

        List<Message> first = ContextCompactor.offloadAndSnip(List.of(toolMessage), runtime);
        String preview = first.getFirst().toolResults().getFirst().content();
        Path spilled = runtime.session().spillDirectory().resolve("tool-1");
        long modified = Files.getLastModifiedTime(spilled).toMillis();
        List<Message> second = ContextCompactor.offloadAndSnip(List.of(toolMessage), runtime);

        assertTrue(preview.contains("original size: 60000 bytes"));
        assertTrue(preview.contains(spilled.toString()));
        assertTrue(preview.contains("文件读取工具"));
        assertEquals(60_000, Files.size(spilled));
        assertEquals(preview, second.getFirst().toolResults().getFirst().content());
        assertEquals(modified, Files.getLastModifiedTime(spilled).toMillis());
    }

    @Test
    void offloadsEnoughResultsToBringTheAggregateUnderTheLimit() throws Exception {
        SessionRuntime runtime = SessionRuntime.create(temporaryDirectory, 200_000);
        List<ToolResult> results = List.of(
                new ToolResult("first", "a".repeat(45_000), false),
                new ToolResult("second", "b".repeat(45_000), false),
                new ToolResult("third", "c".repeat(130_000), false));
        Message toolMessage = new Message(Message.Role.TOOL, "", List.of(), results);

        List<Message> rewritten = ContextCompactor.offloadAndSnip(List.of(toolMessage), runtime);
        List<ToolResult> output = rewritten.getFirst().toolResults();
        int bytes = output.stream().mapToInt(result -> Token.utf8Bytes(result.content())).sum();

        assertTrue(bytes <= CompactConstants.MESSAGE_AGGREGATE_LIMIT);
        assertTrue(output.stream().anyMatch(result -> result.content().contains("[content offloaded]")));
        assertTrue(Files.exists(runtime.session().spillDirectory().resolve("third")));
    }

    @Test
    void manualCompactionUsesAnEmptyToolListAndReplacesTheConversation() throws Exception {
        SessionRuntime runtime = SessionRuntime.create(temporaryDirectory, 200_000);
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage("请记录这个目标");
        conversation.addAssistantMessage("我会继续处理。");
        conversation.addUserMessage("继续下一步");
        conversation.addAssistantMessage("正在执行。");
        conversation.addUserMessage("最后一条消息");
        AtomicInteger calls = new AtomicInteger();
        LlmClient client = new LlmClient() {
            @Override
            public BlockingQueue<StreamEvent> stream(
                    ConversationManager request,
                    List<ToolDefinition> tools,
                    List<String> supplements,
                    CancellationToken cancellation) {
                calls.incrementAndGet();
                assertTrue(tools.isEmpty());
                assertTrue(request.getMessages().getFirst().content().contains("<summary>"));
                BlockingQueue<StreamEvent> events = new LinkedBlockingQueue<>();
                events.offer(new StreamEvent.TextDelta(summary()));
                events.offer(new StreamEvent.StreamEnd("stop", 1));
                return events;
            }
        };

        ContextCompactor.Result result = ContextCompactor.manage(
                conversation,
                client,
                List.of(new ToolDefinition("read_file", "读取文件", java.util.Map.of("type", "object"))),
                runtime,
                ContextCompactor.TriggerKind.MANUAL,
                new CancellationToken());

        assertTrue(result.succeeded());
        assertTrue(result.summarized());
        assertEquals(1, calls.get());
        assertEquals(Message.Role.USER, conversation.getMessages().getFirst().role());
        assertTrue(conversation.getMessages().getFirst().content().contains("1. 主要请求和意图"));
        assertFalse(conversation.getMessages().isEmpty());
    }

    private static String summary() {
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
}
