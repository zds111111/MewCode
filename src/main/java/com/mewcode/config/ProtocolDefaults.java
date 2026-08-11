package com.mewcode.config;

/** 各协议未配置上下文窗口时使用的保守默认值。 */
public final class ProtocolDefaults {
    public static final int DEFAULT_ANTHROPIC_CONTEXT_WINDOW = 200_000;
    public static final int DEFAULT_OPENAI_CONTEXT_WINDOW = 128_000;

    private ProtocolDefaults() {
    }
}
