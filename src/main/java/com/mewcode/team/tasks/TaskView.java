package com.mewcode.team.tasks;

/** 给协作工具返回的任务与可执行状态。 */
public record TaskView(Task task, boolean isReady) {
}
