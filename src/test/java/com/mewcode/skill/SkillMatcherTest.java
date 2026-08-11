package com.mewcode.skill;

import com.mewcode.conversation.ConversationManager;
import com.mewcode.llm.CancellationToken;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.StreamEvent;
import com.mewcode.llm.ToolDefinition;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkillMatcherTest {
    @Test
    void selectsAllKnownSkillsInCatalogOrderAndOnlySendsMetadata() {
        RecordingClient client = client("""
                {"skills":["frontend-design","unknown","java-review","frontend-design"]}
                """);
        SkillMatcher matcher = new SkillMatcher(Duration.ofSeconds(1));

        SkillMatchResult result = matcher.match(
                client,
                "开发一个电商网站前端页面",
                List.of(
                        skill("java-review", "审查 Java 代码", "审查 Java 修改", List.of("java")),
                        skill("frontend-design", "设计高质量前端", "开发网站或页面", List.of("frontend", "design"))),
                new CancellationToken());

        assertEquals(List.of("java-review", "frontend-design"), result.skillNames());
        assertTrue(result.warning().isEmpty());
        assertEquals(List.of(), client.tools);
        assertEquals(List.of("开发一个电商网站前端页面"),
                client.conversation.getMessages().stream().map(message -> message.content()).toList());
        String supplement = client.supplements.getFirst();
        assertTrue(supplement.contains("\"name\":\"frontend-design\""));
        assertTrue(supplement.contains("\"when_to_use\":\"开发网站或页面\""));
        assertFalse(supplement.contains("完整 Skill 正文不得出现"));
    }

    @Test
    void rejectsInvalidResponsesAndStreamFailuresWithoutFailingTheTask() {
        SkillMatcher matcher = new SkillMatcher(Duration.ofSeconds(1));

        SkillMatchResult invalid = matcher.match(
                client("不是 JSON"),
                "请求",
                List.of(skill("demo", "描述", "", List.of())),
                new CancellationToken());
        assertTrue(invalid.skillNames().isEmpty());
        assertTrue(invalid.warning().orElseThrow().contains("格式无效"));

        RecordingClient failed = new RecordingClient();
        failed.events.add(new StreamEvent.Error("网络失败"));
        SkillMatchResult error = matcher.match(
                failed,
                "请求",
                List.of(skill("demo", "描述", "", List.of())),
                new CancellationToken());
        assertTrue(error.skillNames().isEmpty());
        assertTrue(error.warning().orElseThrow().contains("网络失败"));
    }

    @Test
    void cancelsAndTimesOutAsAnEmptyResult() {
        SkillMatcher matcher = new SkillMatcher(Duration.ofMillis(40));
        CancellationToken cancelled = new CancellationToken();
        cancelled.cancel();

        SkillMatchResult cancelledResult = matcher.match(
                new RecordingClient(),
                "请求",
                List.of(skill("demo", "描述", "", List.of())),
                cancelled);
        assertTrue(cancelledResult.skillNames().isEmpty());
        assertTrue(cancelledResult.warning().orElseThrow().contains("已取消"));

        SkillMatchResult timeout = matcher.match(
                new RecordingClient(),
                "请求",
                List.of(skill("demo", "描述", "", List.of())),
                new CancellationToken());
        assertTrue(timeout.skillNames().isEmpty());
        assertTrue(timeout.warning().orElseThrow().contains("超时"));
    }

    private static RecordingClient client(String response) {
        RecordingClient client = new RecordingClient();
        client.events.add(new StreamEvent.TextDelta(response));
        client.events.add(new StreamEvent.StreamEnd("stop", 0));
        return client;
    }

    private static SkillCatalog.SkillMeta skill(
            String name,
            String description,
            String whenToUse,
            List<String> tags) {
        return new SkillCatalog.SkillMeta(name, description, whenToUse, tags, "inline", "", "none");
    }

    private static final class RecordingClient implements LlmClient {
        private final BlockingQueue<StreamEvent> events = new LinkedBlockingQueue<>();
        private List<ToolDefinition> tools = List.of();
        private List<String> supplements = List.of();
        private ConversationManager conversation;

        @Override
        public BlockingQueue<StreamEvent> stream(
                ConversationManager conversation,
                List<ToolDefinition> tools,
                List<String> systemSupplements,
                CancellationToken cancellation) {
            this.conversation = conversation;
            this.tools = List.copyOf(tools);
            this.supplements = List.copyOf(systemSupplements);
            return events;
        }
    }
}
