package com.mewcode.team.tasks;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.team.Persistence;
import com.mewcode.team.filelock.FileLock;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.locks.ReentrantLock;

/** 基于单个 JSON 文件的 Team 共享任务存储。 */
public final class Store {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<List<Task>> TASK_LIST = new TypeReference<>() {
    };

    private final Path path;
    private final ReentrantLock lock = new ReentrantLock();

    public Store(Path path) {
        this.path = path.toAbsolutePath().normalize();
    }

    public String create(Task task) throws IOException {
        lock.lock();
        try (FileLock.Handle ignored = FileLock.acquire(lockPath())) {
            List<Task> tasks = new ArrayList<>(readUnlocked());
            String id = nextId(tasks);
            long now = System.currentTimeMillis();
            tasks.add(new Task(
                    id,
                    task.title(),
                    task.description(),
                    task.status(),
                    task.assignee(),
                    task.blockedBy(),
                    task.blocks(),
                    task.createdAt() == 0 ? now : task.createdAt(),
                    now));
            writeUnlocked(tasks);
            return id;
        } finally {
            lock.unlock();
        }
    }

    public Optional<Task> get(String id) throws IOException {
        lock.lock();
        try {
            return readUnlocked().stream().filter(task -> task.id().equals(id)).findFirst();
        } finally {
            lock.unlock();
        }
    }

    public List<TaskView> list(Filter filter) throws IOException {
        lock.lock();
        try {
            List<Task> tasks = readUnlocked();
            return tasks.stream()
                    .filter(task -> filter.status().isEmpty() || task.status() == filter.status().orElseThrow())
                    .map(task -> new TaskView(task, isReady(task, tasks)))
                    .toList();
        } finally {
            lock.unlock();
        }
    }

    public void update(String id, Patch patch) throws IOException {
        lock.lock();
        try (FileLock.Handle ignored = FileLock.acquire(lockPath())) {
            List<Task> tasks = new ArrayList<>(readUnlocked());
            int index = indexOf(tasks, id);
            if (index < 0) {
                throw new IllegalArgumentException("未找到 Team 任务：" + id);
            }
            Task current = tasks.get(index);
            LinkedHashSet<String> blocks = new LinkedHashSet<>(current.blocks());
            LinkedHashSet<String> blockedBy = new LinkedHashSet<>(current.blockedBy());
            blocks.addAll(patch.addBlocks());
            blocks.removeAll(patch.removeBlocks());
            blockedBy.addAll(patch.addBlockedBy());
            blockedBy.removeAll(patch.removeBlockedBy());
            Task updated = new Task(
                    current.id(),
                    patch.title().orElse(current.title()),
                    patch.description().orElse(current.description()),
                    patch.status().orElse(current.status()),
                    patch.assignee().orElse(current.assignee()),
                    List.copyOf(blockedBy),
                    List.copyOf(blocks),
                    current.createdAt(),
                    System.currentTimeMillis());
            tasks.set(index, updated);

            for (String dependencyId : patch.addBlockedBy()) {
                updateDependencyBlocks(tasks, dependencyId, id, true);
            }
            for (String dependencyId : patch.removeBlockedBy()) {
                updateDependencyBlocks(tasks, dependencyId, id, false);
            }
            for (String blockedId : patch.addBlocks()) {
                updateDependencyBlockedBy(tasks, blockedId, id, true);
            }
            for (String blockedId : patch.removeBlocks()) {
                updateDependencyBlockedBy(tasks, blockedId, id, false);
            }
            writeUnlocked(tasks);
        } finally {
            lock.unlock();
        }
    }

    private List<Task> readUnlocked() throws IOException {
        if (!Files.isRegularFile(path)) {
            return List.of();
        }
        return List.copyOf(JSON.readValue(Files.readAllBytes(path), TASK_LIST));
    }

    private void writeUnlocked(List<Task> tasks) throws IOException {
        Persistence.atomicWriteJson(path, tasks);
    }

    private Path lockPath() {
        return path.resolveSibling(path.getFileName() + ".lock");
    }

    private static String nextId(List<Task> tasks) {
        while (true) {
            String candidate = "task_%06x".formatted(ThreadLocalRandom.current().nextInt(0x1000000));
            if (tasks.stream().noneMatch(task -> task.id().equals(candidate))) {
                return candidate;
            }
        }
    }

    private static int indexOf(List<Task> tasks, String id) {
        for (int index = 0; index < tasks.size(); index++) {
            if (tasks.get(index).id().equals(id)) {
                return index;
            }
        }
        return -1;
    }

    private static boolean isReady(Task task, List<Task> all) {
        return task.blockedBy().stream().allMatch(id -> all.stream()
                .anyMatch(candidate -> candidate.id().equals(id) && candidate.status() == Status.COMPLETED));
    }

    private static void updateDependencyBlocks(List<Task> tasks, String dependencyId, String taskId, boolean add) {
        int index = indexOf(tasks, dependencyId);
        if (index < 0) {
            return;
        }
        Task dependency = tasks.get(index);
        LinkedHashSet<String> blocks = new LinkedHashSet<>(dependency.blocks());
        if (add) {
            blocks.add(taskId);
        } else {
            blocks.remove(taskId);
        }
        tasks.set(index, new Task(
                dependency.id(),
                dependency.title(),
                dependency.description(),
                dependency.status(),
                dependency.assignee(),
                dependency.blockedBy(),
                List.copyOf(blocks),
                dependency.createdAt(),
                System.currentTimeMillis()));
    }

    private static void updateDependencyBlockedBy(List<Task> tasks, String blockedId, String taskId, boolean add) {
        int index = indexOf(tasks, blockedId);
        if (index < 0) {
            return;
        }
        Task blocked = tasks.get(index);
        LinkedHashSet<String> blockedBy = new LinkedHashSet<>(blocked.blockedBy());
        if (add) {
            blockedBy.add(taskId);
        } else {
            blockedBy.remove(taskId);
        }
        tasks.set(index, new Task(
                blocked.id(),
                blocked.title(),
                blocked.description(),
                blocked.status(),
                blocked.assignee(),
                List.copyOf(blockedBy),
                blocked.blocks(),
                blocked.createdAt(),
                System.currentTimeMillis()));
    }
}
