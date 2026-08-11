package com.mewcode.skill;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;

/** 一次自动 Skill 语义匹配的已校验结果。 */
public record SkillMatchResult(List<String> skillNames, Optional<String> warning) {
    public SkillMatchResult {
        skillNames = List.copyOf(new LinkedHashSet<>(skillNames == null ? List.of() : skillNames));
        warning = warning == null
                ? Optional.empty()
                : warning.map(String::strip).filter(message -> !message.isBlank());
    }

    public static SkillMatchResult empty(String warning) {
        return new SkillMatchResult(List.of(), Optional.ofNullable(warning));
    }
}
