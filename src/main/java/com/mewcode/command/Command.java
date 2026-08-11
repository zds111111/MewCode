package com.mewcode.command;

import java.util.List;
import java.util.Objects;

/** 一条可由注册中心发现和分发的命令。 */
public record Command(
        String name,
        List<String> aliases,
        String description,
        Kind kind,
        boolean hidden,
        Handler handler) {
    public Command {
        name = requireNormalizedName(name, "命令名称");
        aliases = aliases == null ? List.of() : aliases.stream()
                .map(alias -> requireNormalizedName(alias, "命令别名"))
                .toList();
        description = Objects.requireNonNullElse(description, "").strip();
        kind = Objects.requireNonNull(kind, "命令类型不能为空");
        handler = Objects.requireNonNull(handler, "命令处理器不能为空");
    }

    private static String requireNormalizedName(String value, String label) {
        if (value == null || !value.matches("[a-z][a-z0-9_-]*")) {
            throw new IllegalArgumentException(label + "必须是小写字母开头且不含 / 的标识符：" + value);
        }
        return value;
    }

    @FunctionalInterface
    public interface Handler {
        void handle(Ui ui) throws Exception;
    }
}
