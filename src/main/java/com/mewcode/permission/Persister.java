package com.mewcode.permission;

import com.mewcode.llm.ToolCall;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Optional;

/** 将一次批准安全地转成精确的本地 allow 规则。 */
final class Persister {
    private Persister() {
    }

    static Optional<Rule> ruleFor(ToolCall call, Path root) {
        Settings.TargetInfo target = Settings.extractTarget(call);
        if (!target.ok()) {
            return Optional.empty();
        }
        String friendly = Settings.friendlyName(call.name());
        if ("bash".equals(call.name())) {
            return Optional.of(new Rule(
                    friendly,
                    new GlobMatcher(escapeGlob(target.target()), true),
                    true,
                    escapeGlob(target.target())));
        }
        if (!target.file() || !Sandbox.sandboxOK(root, target.target())) {
            return Optional.empty();
        }
        try {
            String relative = root.relativize(Sandbox.resolvePath(root, target.target()))
                    .toString()
                    .replace('\\', '/');
            return Optional.of(new Rule(
                    friendly,
                    new GlobMatcher(escapeGlob(relative), false),
                    true,
                    escapeGlob(relative)));
        } catch (IOException exception) {
            return Optional.empty();
        }
    }

    static String text(Rule rule) {
        return rule.rawPattern().isEmpty() ? rule.tool() : rule.tool() + "(" + rule.rawPattern() + ")";
    }

    private static String escapeGlob(String value) {
        return value.replace("\\", "\\\\")
                .replace("*", "\\*")
                .replace("?", "\\?")
                .replace("[", "\\[")
                .replace("]", "\\]");
    }
}
