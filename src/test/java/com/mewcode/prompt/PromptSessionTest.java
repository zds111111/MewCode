package com.mewcode.prompt;

import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PromptSessionTest {
    @Test
    void injectsFullPlanDirectiveOnFirstSixthAndEleventhRequests() {
        PromptSession session = new PromptSession(context());
        session.enterPlanMode();

        for (int request = 1; request <= 11; request++) {
            String supplement = session.nextSupplement(true);
            boolean fullDirective = supplement.contains("你当前处于计划模式。只能使用");
            if (request == 1 || request == 6 || request == 11) {
                assertTrue(fullDirective, "第 %d 次请求应注入完整约束".formatted(request));
            } else {
                assertFalse(fullDirective, "第 %d 次请求应注入精简提醒".formatted(request));
                assertTrue(supplement.contains("仍处于计划模式"));
            }
        }
    }

    @Test
    void resetsPlanDirectiveScheduleAfterLeavingAndReenteringPlanMode() {
        PromptSession session = new PromptSession(context());
        session.enterPlanMode();
        session.nextSupplement(true);
        session.nextSupplement(true);
        session.exitPlanMode();

        String normal = session.nextSupplement(false);
        assertFalse(normal.contains("计划模式约束"));

        session.enterPlanMode();
        String restarted = session.nextSupplement(true);
        assertTrue(restarted.contains("你当前处于计划模式。只能使用"));
    }

    @Test
    void updatesCustomInstructionsAndLongTermMemoryForFollowingRequests() {
        PromptSession session = new PromptSession(context());
        session.setCustomInstructions("项目规则");
        session.setLongTermMemory("用户偏好");

        String supplement = session.nextSupplement(false);

        assertTrue(supplement.contains("自定义指令\n项目规则"));
        assertTrue(supplement.contains("长期记忆\n用户偏好"));
    }

    @Test
    void clearsOnlyTaskSkillContext() {
        PromptSession session = new PromptSession(context());
        session.setCustomInstructions("项目规则");
        session.setLongTermMemory("用户偏好");
        session.setTaskSkills("## Active Skills\n\n### frontend-design\n\n设计页面。");

        String active = session.nextSupplement(false);
        assertTrue(active.contains("已激活的 Skill"));
        assertTrue(active.contains("frontend-design"));

        session.clearTaskSkills();
        String cleared = session.nextSupplement(false);
        assertFalse(cleared.contains("已激活的 Skill"));
        assertTrue(cleared.contains("自定义指令\n项目规则"));
        assertTrue(cleared.contains("长期记忆\n用户偏好"));
    }

    private static PromptContext context() {
        return new PromptContext(
                "当前工作目录：C:\\workspace",
                Optional.empty(),
                Optional.empty(),
                Optional.empty());
    }
}
