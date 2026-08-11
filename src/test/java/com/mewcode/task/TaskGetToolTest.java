package com.mewcode.task;

import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TaskGetToolTest {

    @Test
    void rendersTaskDetailsAsJsonWithTheRuntimeJacksonVersion() {
        BackgroundTask task = new BackgroundTask(
                "task_00000001",
                "review",
                null,
                null,
                "检查实现",
                new AtomicBoolean());

        var result = TaskGetTool.render(task);

        assertFalse(result.isError());
        assertTrue(result.content().contains("\"id\":\"task_00000001\""));
        assertTrue(result.content().contains("\"status\":\"running\""));
    }
}
