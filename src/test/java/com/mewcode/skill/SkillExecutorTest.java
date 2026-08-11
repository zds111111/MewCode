package com.mewcode.skill;

import com.mewcode.conversation.Message;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkillExecutorTest {
    @Test
    void inlineExecutionRendersActivatesAndRecordsInOrder() {
        RecordingHost host = new RecordingHost();
        SkillExecutor executor = new SkillExecutor();
        SkillCatalog.Skill skill = skill("请处理 $ARGUMENTS", "inline", "none");

        String body = executor.executeInline(skill, "当前变更", host);

        assertEquals("请处理 当前变更", body);
        assertEquals(List.of("activate:demo", "record:demo"), host.events);
        assertEquals(body, host.activatedBody);
        assertEquals(body, host.recordedBody);
    }

    @Test
    void addsUserRequestWhenTheBodyHasNoArgumentsPlaceholder() {
        assertEquals("""
                执行检查

                ## User Request

                修复测试
                """.stripTrailing(),
                SkillExecutor.substituteArguments("执行检查", "修复测试"));
        assertEquals("执行检查", SkillExecutor.substituteArguments("执行检查", " "));
    }

    @Test
    void forkExecutionUsesRequestedContextAndModel() {
        RecordingHost host = new RecordingHost();
        host.messages = List.of(
                Message.user("one"),
                Message.assistant("two"),
                Message.user("three"),
                Message.assistant("four"),
                Message.user("five"),
                Message.assistant("six"));
        SkillExecutor executor = new SkillExecutor();

        String result = executor.executeFork(skill("body", "fork", "recent"), "request", host);

        assertEquals("sub-agent result", result);
        assertEquals("body\n\n## User Request\n\nrequest", host.forkBody);
        assertEquals(List.of("two", "three", "four", "five", "six"),
                host.seed.stream().map(Message::content).toList());
        assertEquals("small-model", host.model);
        assertEquals(List.of(), SkillExecutor.buildForkSeed("none", host.messages));
        assertEquals(host.messages, SkillExecutor.buildForkSeed("full", host.messages));
        assertTrue(SkillExecutor.buildForkSeed("recent", host.messages).size() <= SkillExecutor.FORK_RECENT_COUNT);
    }

    private static SkillCatalog.Skill skill(String body, String mode, String forkContext) {
        return new SkillCatalog.Skill(
                new SkillCatalog.SkillMeta("demo", "", "", List.of(), mode, "small-model", forkContext),
                body,
                null,
                true);
    }

    private static final class RecordingHost implements SkillForkHost {
        private final List<String> events = new ArrayList<>();
        private List<Message> messages = List.of();
        private String activatedBody;
        private String recordedBody;
        private String forkBody;
        private List<Message> seed = List.of();
        private String model;

        @Override
        public void activateSkill(String name, String body) {
            events.add("activate:" + name);
            activatedBody = body;
        }

        @Override
        public void recordSkillInvocation(String name, String body) {
            events.add("record:" + name);
            recordedBody = body;
        }

        @Override
        public String runSubAgent(String body, List<Message> seed, String model) {
            forkBody = body;
            this.seed = seed;
            this.model = model;
            return "sub-agent result";
        }

        @Override
        public List<Message> snapshotParentMessages() {
            return messages;
        }
    }
}
