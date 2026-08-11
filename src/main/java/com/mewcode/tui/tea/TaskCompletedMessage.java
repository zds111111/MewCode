package com.mewcode.tui.tea;

/** 后台任务结束后通知 TUI 刷新并展示结果摘要。 */
public record TaskCompletedMessage(String taskId) implements Message {
}
