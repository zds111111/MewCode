package com.mewcode.todo;

import java.util.Objects;

/** 当前会话内的一条待办事项。 */
public record TodoItem(
        String id,
        String content,
        boolean completed,
        long createdAtEpochMillis,
        Long completedAtEpochMillis) {
    public TodoItem {
        id = Objects.requireNonNull(id, "id").strip();
        content = Objects.requireNonNull(content, "content").strip();
        if (id.isEmpty()) {
            throw new IllegalArgumentException("待办 ID 不能为空");
        }
        if (content.isEmpty()) {
            throw new IllegalArgumentException("待办内容不能为空");
        }
        if (createdAtEpochMillis < 0) {
            throw new IllegalArgumentException("待办创建时间无效");
        }
        if (completed && completedAtEpochMillis == null) {
            throw new IllegalArgumentException("已完成待办缺少完成时间");
        }
        if (!completed && completedAtEpochMillis != null) {
            throw new IllegalArgumentException("未完成待办不应包含完成时间");
        }
    }

    public TodoItem complete(long completedAt) {
        return new TodoItem(id, content, true, createdAtEpochMillis, completedAt);
    }
}
