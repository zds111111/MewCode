package com.mewcode.skill;

import java.util.Objects;

/**
 * 归一化后的 GitHub Skill 来源。
 */
public record SkillSource(String owner, String repository, String ref, String path) {
    public SkillSource {
        owner = required(owner, "仓库所有者");
        repository = required(repository, "仓库名称");
        ref = ref == null ? "" : ref.strip();
        path = path == null ? "" : path.strip().replace('\\', '/');
    }

    public String installName() {
        String candidate = path;
        if (candidate.endsWith("/SKILL.md") || candidate.equals("SKILL.md")) {
            String parent = candidate.equals("SKILL.md")
                    ? ""
                    : candidate.substring(0, candidate.length() - "/SKILL.md".length());
            int slash = parent.lastIndexOf('/');
            candidate = slash < 0 ? parent : parent.substring(slash + 1);
        }
        int slash = candidate.lastIndexOf('/');
        candidate = slash < 0 ? candidate : candidate.substring(slash + 1);
        return candidate.isBlank() ? repository : candidate;
    }

    private static String required(String value, String label) {
        String normalized = Objects.requireNonNullElse(value, "").strip();
        if (normalized.isBlank()) {
            throw new IllegalArgumentException(label + "不能为空");
        }
        return normalized;
    }
}
