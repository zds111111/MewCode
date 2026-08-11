package com.mewcode.compact;

import java.util.Locale;

/** 统一表示供应商拒绝过长提示词的异常。 */
public final class PromptTooLongException extends RuntimeException {
    public PromptTooLongException(String message) {
        super(message);
    }

    public PromptTooLongException(Throwable cause) {
        super(cause == null ? null : cause.getMessage(), cause);
    }

    public static boolean matches(Throwable error) {
        if (error instanceof PromptTooLongException) {
            return true;
        }
        String message = error == null || error.getMessage() == null
                ? ""
                : error.getMessage().toLowerCase(Locale.ROOT);
        return message.contains("prompt_too_long")
                || message.contains("context_length_exceeded")
                || message.contains("context length")
                || message.contains("too many tokens")
                || message.contains("maximum context");
    }
}
