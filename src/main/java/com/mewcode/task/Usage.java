package com.mewcode.task;

/** 后台任务累计的 token 使用量。 */
public record Usage(long input, long output) {
    public Usage plus(com.mewcode.llm.Usage other) {
        return other == null ? this : new Usage(input + other.inputTokens(), output + other.outputTokens());
    }
}
