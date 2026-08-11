package com.mewcode.team.tasks;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StoreTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void createsTasksAndMaintainsBidirectionalDependencies() throws Exception {
        Store store = new Store(temporaryDirectory.resolve("tasks.json"));
        String dependency = store.create(new Task("", "dependency", "", Status.PENDING, "", List.of(), List.of(), 0, 0));
        String target = store.create(new Task("", "target", "", Status.PENDING, "", List.of(), List.of(), 0, 0));

        store.update(target, new Patch(
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                Optional.empty(),
                List.of(),
                List.of(dependency),
                List.of(),
                List.of()));

        Task dependencyTask = store.get(dependency).orElseThrow();
        Task targetTask = store.get(target).orElseThrow();
        assertTrue(target.matches("task_[0-9a-f]{6}"));
        assertEquals(List.of(target), dependencyTask.blocks());
        assertEquals(List.of(dependency), targetTask.blockedBy());
        assertFalse(store.list(new Filter(Optional.of(Status.PENDING))).stream()
                .filter(view -> view.task().id().equals(target))
                .findFirst()
                .orElseThrow()
                .isReady());

        store.update(dependency, new Patch(
                Optional.empty(),
                Optional.empty(),
                Optional.of(Status.COMPLETED),
                Optional.empty(),
                List.of(),
                List.of(),
                List.of(),
                List.of()));

        assertTrue(store.list(new Filter(Optional.of(Status.PENDING))).stream()
                .filter(view -> view.task().id().equals(target))
                .findFirst()
                .orElseThrow()
                .isReady());
    }
}
