package com.mewcode.llm;

import java.util.Objects;
import java.util.OptionalLong;

/**
 * 一轮模型请求消耗的输入、输出与可选缓存 token 数。
 */
public record Usage(
        long inputTokens,
        long outputTokens,
        OptionalLong cacheReadInputTokens,
        OptionalLong cacheCreationInputTokens) {

    public Usage {
        Objects.requireNonNull(cacheReadInputTokens, "cacheReadInputTokens");
        Objects.requireNonNull(cacheCreationInputTokens, "cacheCreationInputTokens");
    }

    public Usage(long inputTokens, long outputTokens) {
        this(inputTokens, outputTokens, OptionalLong.empty(), OptionalLong.empty());
    }

    public Usage plus(Usage other) {
        Objects.requireNonNull(other, "other");
        return new Usage(
                inputTokens + other.inputTokens,
                outputTokens + other.outputTokens,
                addOptional(cacheReadInputTokens, other.cacheReadInputTokens),
                addOptional(cacheCreationInputTokens, other.cacheCreationInputTokens));
    }

    public boolean hasCacheMetrics() {
        return cacheReadInputTokens.isPresent() || cacheCreationInputTokens.isPresent();
    }

    private static OptionalLong addOptional(OptionalLong left, OptionalLong right) {
        if (left.isEmpty() && right.isEmpty()) {
            return OptionalLong.empty();
        }
        return OptionalLong.of(left.orElse(0) + right.orElse(0));
    }
}
