package com.mewcode.todo;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TodoStoreTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void persistsAndIsolatesTodosBySessionDirectory() throws Exception {
        Path firstSession = temporaryDirectory.resolve("first");
        Path secondSession = temporaryDirectory.resolve("second");
        TodoStore first = new TodoStore(firstSession);
        TodoItem umbrella = first.add("明天带伞");

        assertEquals("todo-0001", umbrella.id());
        assertTrue(Files.isRegularFile(first.file()));
        assertEquals("明天带伞", new TodoStore(firstSession).list().getFirst().content());

        TodoStore second = new TodoStore(secondSession);
        TodoItem weeklyReport = second.add("提交周报");
        assertEquals("todo-0001", weeklyReport.id());
        assertEquals(1, first.list().size());
        assertEquals(1, second.list().size());
        assertEquals("明天带伞", first.list().getFirst().content());
        assertEquals("提交周报", second.list().getFirst().content());

        TodoItem completed = new TodoStore(firstSession).complete(umbrella.id()).orElseThrow();
        assertTrue(completed.completed());
        assertTrue(new TodoStore(firstSession).list().getFirst().completed());
        assertFalse(new TodoStore(secondSession).list().getFirst().completed());
    }

    @Test
    void returnsEmptyForMissingFileAndReportsCorruptJson() throws Exception {
        Path session = temporaryDirectory.resolve("session");
        TodoStore store = new TodoStore(session);
        assertTrue(store.list().isEmpty());

        Files.createDirectories(session);
        Files.writeString(session.resolve("todos.json"), "{not json}");

        assertThrows(IOException.class, store::list);
    }

    @Test
    void rejectsBlankContentAndUnknownTodoId() throws Exception {
        TodoStore store = new TodoStore(temporaryDirectory.resolve("session"));

        assertThrows(IllegalArgumentException.class, () -> store.add("  "));
        assertTrue(store.complete("todo-9999").isEmpty());
    }
}
