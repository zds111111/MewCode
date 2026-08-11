package com.mewcode.tui.tea;

/** Lead 邮箱 watcher 投递给 TUI 的更新信号。 */
public record LeadMailMessage(int count) implements Message {
}
