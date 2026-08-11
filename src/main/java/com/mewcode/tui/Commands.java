package com.mewcode.tui;

import com.mewcode.agent.CompactEvent;

/** 与压缩事件相关的终端提示文本。 */
public final class Commands {
    private Commands() {
    }

    public static String formatCompactNotice(CompactEvent event) {
        return switch (event.phase()) {
            case BEFORE_AUTO -> "正在压缩上下文...";
            case BEFORE_EMERGENCY -> "上下文撞墙，自动压缩中...";
            case AFTER_AUTO, AFTER_EMERGENCY -> event.error() == null
                    ? "已压缩 token 从 %d 降至 %d".formatted(
                            event.beforeTokens(), event.afterTokens())
                    : "压缩失败: " + event.error().getMessage();
        };
    }
}
