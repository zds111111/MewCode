package com.mewcode.skill;

/**
 * inline Skill 与宿主会话之间的最小交互边界。
 */
public interface SkillHost {
    void activateSkill(String name, String body);

    void recordSkillInvocation(String name, String body);
}
