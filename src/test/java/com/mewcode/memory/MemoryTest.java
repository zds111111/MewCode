package com.mewcode.memory;

import com.mewcode.conversation.ConversationManager;
import com.mewcode.conversation.Message;
import com.mewcode.llm.CancellationToken;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.StreamEvent;
import com.mewcode.llm.ToolDefinition;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MemoryTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void createsUpdatesAndDeletesNotesAlongWithTheirIndexLines() throws Exception {
        Store store = new Store(temporaryDirectory.resolve("memory"));
        store.apply(List.of(new UpdateAction(
                "create",
                "user",
                "user_preference",
                "简洁回复",
                "terse_replies",
                "用户希望简洁回复。",
                null)));

        Path note = temporaryDirectory.resolve("memory").resolve("user_preference_terse_replies.md");
        assertTrue(Files.isRegularFile(note));
        assertTrue(Files.readString(note).contains("type: user_preference"));
        assertTrue(store.loadIndex().contains("简洁回复"));

        store.apply(List.of(new UpdateAction(
                "update",
                "user",
                null,
                "更简洁的回复",
                null,
                "用户希望只给结论。",
                "user_preference_terse_replies.md")));
        assertTrue(Files.readString(note).contains("更简洁的回复"));
        assertFalse(store.loadIndex().contains("简洁回复 —"));
        assertTrue(store.loadIndex().contains("更简洁的回复"));

        store.apply(List.of(new UpdateAction(
                "delete",
                "user",
                null,
                null,
                null,
                null,
                "user_preference_terse_replies.md")));
        assertFalse(Files.exists(note));
        assertTrue(store.loadIndex().isBlank());
    }

    @Test
    void mergesProjectIndexBeforeUserIndexAndTruncatesAtUtf8Boundary() throws Exception {
        Path project = temporaryDirectory.resolve("project-memory");
        Path user = temporaryDirectory.resolve("user-memory");
        Files.createDirectories(project);
        Files.createDirectories(user);
        Files.writeString(project.resolve("MEMORY.md"), "- [project_knowledge] 项目规则 — 使用 Java\n");
        Files.writeString(user.resolve("MEMORY.md"), "- [user_preference] 用户规则 — 使用中文\n");

        Manager manager = new Manager(project, user);
        String index = manager.loadIndex();
        assertTrue(index.indexOf("项目规则") < index.indexOf("用户规则"));

        Files.writeString(project.resolve("MEMORY.md"), "中".repeat(20_000));
        String truncated = manager.loadIndex();
        assertTrue(truncated.endsWith("(index truncated)"));
        assertTrue(truncated.getBytes(java.nio.charset.StandardCharsets.UTF_8).length <= 25 * 1024);
    }

    @Test
    void listsBothScopesAndDeletesTheSelectedNoteWithAnUpdatedIndex() throws Exception {
        Path project = temporaryDirectory.resolve("project-memory");
        Path user = temporaryDirectory.resolve("user-memory");
        Store projectStore = new Store(project);
        Store userStore = new Store(user);
        projectStore.apply(List.of(createAction(
                "project",
                "project_knowledge",
                "项目规则",
                "project_rule",
                "项目使用 Java 21。")));
        userStore.apply(List.of(createAction(
                "user",
                "user_preference",
                "用户偏好",
                "user_preference",
                "用户偏好简洁回答。")));
        AtomicReference<String> updatedIndex = new AtomicReference<>();
        Manager manager = new Manager(project, user, null, "", updatedIndex::set);

        MemoryListing listing = manager.listNotes();

        assertEquals(2, listing.entries().size());
        assertEquals(MemoryScope.PROJECT, listing.entries().getFirst().scope());
        MemoryEntry userEntry = listing.entries().stream()
                .filter(entry -> entry.scope() == MemoryScope.USER)
                .findFirst()
                .orElseThrow();

        assertTrue(manager.deleteNote(userEntry));
        assertFalse(Files.exists(user.resolve("user_preference_user_preference.md")));
        assertFalse(Files.readString(user.resolve("MEMORY.md")).contains("用户偏好"));
        assertFalse(updatedIndex.get().contains("用户偏好"));
    }

    @Test
    void listsLoadedMemoryFileNamesWithoutReadingTheirContents() throws Exception {
        Path project = temporaryDirectory.resolve("project-memory");
        Path user = temporaryDirectory.resolve("user-memory");
        new Store(project).apply(List.of(createAction(
                "project",
                "project_knowledge",
                "项目规则",
                "project_rule",
                "项目使用 Java 21。")));
        new Store(user).apply(List.of(createAction(
                "user",
                "user_preference",
                "用户偏好",
                "user_preference",
                "用户偏好简洁回答。")));

        List<String> files = new Manager(project, user).loadedFileNames();

        assertEquals(List.of(
                "project_knowledge_project_rule.md",
                "user_preference_user_preference.md"), files);
    }

    @Test
    void keepsReadableNotesWhenAnotherNoteIsMalformed() throws Exception {
        Path project = temporaryDirectory.resolve("project-memory");
        Store store = new Store(project);
        store.apply(List.of(createAction(
                "project",
                "project_knowledge",
                "有效笔记",
                "valid_note",
                "这是有效内容。")));
        Files.writeString(project.resolve("broken.md"), "not valid frontmatter");

        MemoryListing listing = new Manager(project, temporaryDirectory.resolve("user-memory")).listNotes();

        assertEquals(1, listing.entries().size());
        assertFalse(listing.warnings().isEmpty());
    }

    @Test
    void serializesAutomaticUpdatesAndManualDeletes() throws Exception {
        Path project = temporaryDirectory.resolve("project-memory");
        Path user = temporaryDirectory.resolve("user-memory");
        Store store = new Store(project);
        store.apply(List.of(createAction(
                "project",
                "project_knowledge",
                "旧规则",
                "old_rule",
                "需要删除的旧规则。")));
        CountDownLatch updatesCompleted = new CountDownLatch(2);
        LlmClient client = new LlmClient() {
            @Override
            public java.util.concurrent.BlockingQueue<StreamEvent> stream(
                    ConversationManager conversation,
                    List<ToolDefinition> tools,
                    List<String> supplements,
                    CancellationToken cancellation) {
                LinkedBlockingQueue<StreamEvent> events = new LinkedBlockingQueue<>();
                events.offer(new StreamEvent.TextDelta("""
                        [{"action":"create","level":"project","type":"project_knowledge",
                        "title":"新规则","slug":"new_rule","content":"自动更新写入的新规则。"}]
                        """));
                events.offer(new StreamEvent.StreamEnd("stop", 1));
                return events;
            }
        };
        Manager manager = new Manager(project, user, client, "test", ignored -> updatesCompleted.countDown());
        MemoryEntry oldEntry = manager.listNotes().entries().getFirst();

        Thread deleteThread = Thread.ofVirtual().start(() -> {
            manager.deleteNote(oldEntry);
        });
        manager.updateAsync(List.of(Message.user("记住新规则")));

        assertTrue(updatesCompleted.await(3, TimeUnit.SECONDS));
        deleteThread.join();
        assertFalse(Files.exists(project.resolve("project_knowledge_old_rule.md")));
        assertTrue(Files.exists(project.resolve("project_knowledge_new_rule.md")));
        assertTrue(Files.readString(project.resolve("MEMORY.md")).contains("新规则"));
    }

    private static UpdateAction createAction(
            String level,
            String type,
            String title,
            String slug,
            String content) {
        return new UpdateAction("create", level, type, title, slug, content, null);
    }

    @Test
    void appliesAsyncLlmActionsWithoutTools() throws Exception {
        Path project = temporaryDirectory.resolve("project-memory");
        Path user = temporaryDirectory.resolve("user-memory");
        CountDownLatch updated = new CountDownLatch(1);
        AtomicReference<List<ToolDefinition>> seenTools = new AtomicReference<>();
        LlmClient client = new LlmClient() {
            @Override
            public java.util.concurrent.BlockingQueue<StreamEvent> stream(
                    ConversationManager conversation,
                    List<ToolDefinition> tools,
                    List<String> supplements,
                    CancellationToken cancellation) {
                seenTools.set(tools);
                assertTrue(supplements.getFirst().contains("维护 MewCode 的长期记忆"));
                assertTrue(conversation.getMessages().getFirst().content().contains("本轮对话"));
                LinkedBlockingQueue<StreamEvent> events = new LinkedBlockingQueue<>();
                events.offer(new StreamEvent.TextDelta("""
                        [{"action":"create","level":"project","type":"project_knowledge",
                        "title":"项目语言","slug":"language","content":"项目使用 Java 21。"}]
                        """));
                events.offer(new StreamEvent.StreamEnd("stop", 1));
                return events;
            }
        };
        Manager manager = new Manager(project, user, client, "test", ignored -> updated.countDown());

        manager.updateAsync(List.of(Message.user("记住这个项目使用 Java 21")));

        assertTrue(updated.await(3, TimeUnit.SECONDS));
        assertEquals(List.of(), seenTools.get());
        assertTrue(Files.isRegularFile(project.resolve("project_knowledge_language.md")));
        assertTrue(manager.loadIndex().contains("项目语言"));
    }
}
