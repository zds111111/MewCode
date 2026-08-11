package com.mewcode.command;

import java.util.List;

final class BuiltinLocal {
    private BuiltinLocal() {
    }

    static void help(CommandRegistry registry, Ui ui) {
        List<Command> commands = registry.visible();
        int width = commands.stream().mapToInt(command -> command.name().length() + 1).max().orElse(1);
        for (Command command : commands) {
            ui.println(("%-" + width + "s  %s").formatted("/" + command.name(), command.description()));
        }
    }

    static void status(Ui ui) {
        ui.println("%-10s %s".formatted("Mode:", ui.mode().displayName()));
        ui.println("%-10s %s".formatted("Tokens:", "↑%d ↓%d".formatted(ui.inputTokens(), ui.outputTokens())));
        ui.println("%-10s %d".formatted("Tools:", ui.toolCount()));
        ui.println("%-10s %d".formatted("Memories:", ui.memoryCount()));
        ui.println("%-10s %s".formatted("Model:", ui.modelName()));
        ui.println("%-10s %s".formatted("Directory:", ui.workingDirectory()));
    }

    static void memory(Ui ui) {
        List<String> files = ui.memoryFileNames();
        if (files.isEmpty()) {
            ui.println("无已加载的记忆文件。");
            return;
        }
        files.forEach(ui::println);
    }

    static void permission(Ui ui) {
        ui.println(ui.mode().displayName());
    }

    static void session(Ui ui) {
        ui.println("Session: " + ui.sessionId());
        ui.println("Path: " + ui.sessionPath());
    }

    static void skills(Ui ui) {
        List<String> names = ui.skillNames();
        if (names.isEmpty()) {
            ui.println("No skills installed.\n\nAdd skills to .mewcode/skills/<skill>/SKILL.md");
            return;
        }
        names.forEach(ui::println);
    }

    static void hooks(Ui ui) {
        List<com.mewcode.hook.HookRule> rules = ui.hookRules();
        if (rules.isEmpty()) {
            ui.println("No hooks loaded.");
            return;
        }
        com.mewcode.hook.Event current = null;
        for (com.mewcode.hook.HookRule rule : rules) {
            if (rule.event() != current) {
                current = rule.event();
                ui.println(current.wireName() + ":");
            }
            String flags = (rule.onlyOnce() ? " [once]" : "") + (rule.async() ? " [async]" : "");
            ui.println("  %s  %s  %s%s".formatted(
                    rule.name(),
                    rule.event().wireName(),
                    actionType(rule.action()),
                    flags));
        }
        ui.println("Loaded from: " + String.join(", ", ui.hookSources()));
    }

    private static String actionType(com.mewcode.hook.Action action) {
        return switch (action) {
            case com.mewcode.hook.Action.Shell ignored -> "shell";
            case com.mewcode.hook.Action.Prompt ignored -> "prompt";
            case com.mewcode.hook.Action.Http ignored -> "http";
            case com.mewcode.hook.Action.Subagent ignored -> "subagent";
        };
    }
}
