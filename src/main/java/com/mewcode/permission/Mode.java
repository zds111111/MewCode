package com.mewcode.permission;

import java.util.Locale;
import java.util.Optional;

/** 权限模式及其面向配置文件的名称。 */
public enum Mode {
    DEFAULT("default", "DEFAULT"),
    ACCEPT_EDITS("acceptEdits", "ACCEPT EDITS"),
    PLAN("plan", "PLAN"),
    BYPASS("bypassPermissions", "BYPASS");

    private final String displayName;
    private final String statusLabel;

    Mode(String displayName, String statusLabel) {
        this.displayName = displayName;
        this.statusLabel = statusLabel;
    }

    public String displayName() {
        return displayName;
    }

    public String statusLabel() {
        return statusLabel;
    }

    public static Optional<Mode> parse(String value) {
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        String normalized = value.trim().toLowerCase(Locale.ROOT);
        return switch (normalized) {
            case "default" -> Optional.of(DEFAULT);
            case "acceptedits", "accept_edits", "accept-edits" -> Optional.of(ACCEPT_EDITS);
            case "plan" -> Optional.of(PLAN);
            case "bypasspermissions", "bypass", "bypass_permissions", "bypass-permissions" ->
                    Optional.of(BYPASS);
            default -> Optional.empty();
        };
    }
}
