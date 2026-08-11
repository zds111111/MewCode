package com.mewcode.compact;

/** 上下文摘要或恢复过程中无法继续时抛出的异常。 */
public final class CompactException extends Exception {
    public CompactException(String message) {
        super(message);
    }

    public CompactException(String message, Throwable cause) {
        super(message, cause);
    }
}
