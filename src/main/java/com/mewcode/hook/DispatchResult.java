package com.mewcode.hook;

import java.util.List;

/** 一次事件分派收集到的拦截信号和下一次请求的提示词注入。 */
public record DispatchResult(boolean blocked, String reason, String blockingHookName, List<String> injectedPrompts) {
    public DispatchResult {
        reason = reason == null ? "" : reason;
        blockingHookName = blockingHookName == null ? "" : blockingHookName;
        injectedPrompts = List.copyOf(injectedPrompts == null ? List.of() : injectedPrompts);
    }

    public static DispatchResult empty() {
        return new DispatchResult(false, "", "", List.of());
    }
}
