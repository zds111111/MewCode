package com.mewcode.tui.tea;

import com.mewcode.llm.CancellationToken;
import com.mewcode.skill.SkillMatchResult;

/** 自动 Skill 匹配完成后回到 TUI 主循环的异步消息。 */
public record SkillMatchMessage(
        CancellationToken cancellation,
        SkillMatchResult result) implements Message {
}
