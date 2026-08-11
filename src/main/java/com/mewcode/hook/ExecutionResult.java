package com.mewcode.hook;

/** 单条 Hook 动作的执行结果；失败不会中断 Agent 主流程。 */
public record ExecutionResult(boolean blocked, String reason, String prompt, Throwable error) {
    public static ExecutionResult empty() {
        return new ExecutionResult(false, "", null, null);
    }

    public static ExecutionResult failed(Throwable error) {
        return new ExecutionResult(false, "", null, error);
    }
}
