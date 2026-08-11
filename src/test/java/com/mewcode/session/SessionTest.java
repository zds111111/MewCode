package com.mewcode.session;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.compact.state.SessionContext;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.conversation.Message;
import com.mewcode.llm.ToolCall;
import com.mewcode.llm.ToolResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.FileTime;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SessionTest {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final DateTimeFormatter ID_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    @TempDir
    Path temporaryDirectory;

    @Test
    void createsNewFormatSessionDirectoryAndAppendsMessages() throws Exception {
        SessionContext context = SessionContext.create(temporaryDirectory);
        assertTrue(context.sessionId().matches("\\d{8}-\\d{6}-[0-9a-f]{4}"));
        assertTrue(Files.isDirectory(context.sessionDirectory()));
        assertTrue(Files.isDirectory(context.spillDirectory()));
        assertNotNull(SessionContext.parseSessionTime(context.sessionId()));

        try (Writer writer = Writer.create(context.sessionDirectory())) {
            writer.setModel("test-model");
            ConversationManager conversation = new ConversationManager(writer::onAppend, writer::onReplace);
            conversation.addUserMessage("你好");
            conversation.addAssistantMessage("你好，有什么可以帮你？");
        }

        List<String> lines = Files.readAllLines(context.sessionDirectory().resolve("conversation.jsonl"));
        assertEquals(2, lines.size());
        JsonNode first = JSON.readTree(lines.getFirst());
        assertEquals("user", first.path("role").asText());
        assertEquals("test-model", first.path("model").asText());
        assertEquals("assistant", JSON.readTree(lines.get(1)).path("role").asText());
    }

    @Test
    void restoresAfterCompactAndSkipsBadLinesAndOrphanedCalls() throws Exception {
        SessionContext context = SessionContext.create(temporaryDirectory);
        try (Writer writer = Writer.create(context.sessionDirectory())) {
            writer.setModel("test-model");
            ConversationManager conversation = new ConversationManager(writer::onAppend, writer::onReplace);
            conversation.addUserMessage("旧消息");
            conversation.addAssistantMessage("旧回复");
            conversation.replaceMessages(List.of(Message.user("摘要后消息")));
            conversation.addAssistantToolCalls("工具调用中", List.of(new ToolCall("call-1", "read_file", "{}")));
        }
        Files.writeString(
                context.sessionDirectory().resolve("conversation.jsonl"),
                "{invalid json}\n",
                java.nio.file.StandardOpenOption.APPEND);

        SessionLoader.LoadedSession loaded = SessionLoader.loadSession(context.sessionDirectory());

        assertEquals(List.of(Message.user("摘要后消息")), loaded.messages());
        assertTrue(loaded.lastTimestamp() > 0);
    }

    @Test
    void listsOnlyNewFormatSessionsAndCleansExpiredDirectories() throws Exception {
        Path sessions = temporaryDirectory.resolve(".mewcode").resolve("sessions");
        Path newest = createSession(sessions, LocalDateTime.now().minusMinutes(1), "newest");
        Path older = createSession(sessions, LocalDateTime.now().minusMinutes(2), "older");
        Path expired = createSession(sessions, LocalDateTime.now().minusDays(31), "expired");
        Path oldFormat = sessions.resolve("1717000000-abc12345");
        Files.createDirectories(oldFormat);
        Files.writeString(oldFormat.resolve("conversation.jsonl"), "{}\n");
        Files.setLastModifiedTime(newest.resolve("conversation.jsonl"), FileTime.from(Instant.now()));
        Files.setLastModifiedTime(older.resolve("conversation.jsonl"), FileTime.from(Instant.now().minusSeconds(60)));
        Files.setLastModifiedTime(
                expired.resolve("conversation.jsonl"),
                FileTime.from(Instant.now().minus(Duration.ofDays(31))));

        List<SessionInfo> listed = SessionList.list(sessions);
        assertEquals(3, listed.size());
        assertEquals("newest", listed.getFirst().title());

        SessionCleaner.cleanExpired(sessions, Duration.ofDays(30));

        assertFalse(Files.exists(expired));
        assertTrue(Files.exists(newest));
        assertTrue(Files.exists(oldFormat));
    }

    private static Path createSession(Path sessions, LocalDateTime time, String title) throws Exception {
        String id = ID_TIME.format(time) + "-a1b2";
        Path directory = sessions.resolve(id);
        Files.createDirectories(directory);
        String line = "{\"role\":\"user\",\"content\":\"%s\",\"ts\":1,\"model\":\"test\"}\n".formatted(title);
        Files.writeString(directory.resolve("conversation.jsonl"), line);
        return directory;
    }
}
