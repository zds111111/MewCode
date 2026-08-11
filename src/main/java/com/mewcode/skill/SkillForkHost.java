package com.mewcode.skill;

import com.mewcode.conversation.Message;

import java.util.List;

/**
 * fork Skill 所需的子 Agent 与父会话能力。
 */
public interface SkillForkHost extends SkillHost {
    String runSubAgent(String body, List<Message> seed, String model);

    List<Message> snapshotParentMessages();
}
