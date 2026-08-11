package com.mewcode.worktree;

import java.util.regex.Pattern;

/** Worktree 名称的安全校验。 */
public final class WorktreeSlug {
    private static final Pattern SEGMENT = Pattern.compile("^[a-zA-Z0-9._-]+$");

    private WorktreeSlug() {
    }

    public static void validate(String name) {
        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException("Worktree 名称不能为空");
        }
        if (name.length() > 64) {
            throw new IllegalArgumentException("Worktree 名称不能超过 64 个字符");
        }
        if (name.startsWith("/") || name.endsWith("/")) {
            throw new IllegalArgumentException("Worktree 名称不能以 / 开头或结尾");
        }
        if (name.contains("//")) {
            throw new IllegalArgumentException("Worktree 名称不能包含连续的 /");
        }
        for (String segment : name.split("/", -1)) {
            if (".".equals(segment) || "..".equals(segment)) {
                throw new IllegalArgumentException("Worktree 名称不能包含 . 或 .. 路径段");
            }
            if (!SEGMENT.matcher(segment).matches()) {
                throw new IllegalArgumentException("Worktree 名称包含非法字符：" + segment);
            }
        }
    }

    public static String flatten(String name) {
        validate(name);
        return name.replace('/', '+');
    }
}
