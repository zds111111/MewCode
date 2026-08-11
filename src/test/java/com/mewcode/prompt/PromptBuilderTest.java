package com.mewcode.prompt;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PromptBuilderTest {
    @Test
    void rendersFixedModulesInPriorityOrderWithBlankLines() {
        String prompt = PromptBuilder.buildStableSystemPrompt();
        List<String> headings = List.of(
                "## 身份",
                "## 系统约束",
                "## 任务模式",
                "## 动作执行",
                "## 工具使用",
                "## 语气风格",
                "## 文本输出");

        int previous = -1;
        for (String heading : headings) {
            int current = prompt.indexOf(heading);
            assertTrue(current > previous, "模块顺序错误：" + heading);
            previous = current;
        }
        assertTrue(prompt.contains("## 身份\n"));
        assertTrue(prompt.contains("\n\n## 系统约束"));
        assertFalse(prompt.contains("当前工作目录"));
        assertFalse(prompt.contains("当前工作环境"));
        assertTrue(prompt.contains("优先使用覆盖当前任务的专用工具"));
        assertTrue(prompt.contains("修改已有文件前必须先读取"));
        assertTrue(prompt.contains("没有合适专用工具时才使用 bash"));
        assertTrue(prompt.contains("不能编造执行结果"));
    }

    @Test
    void rendersTaggedSupplementInReservedModuleOrder() {
        PromptContext context = new PromptContext(
                "当前工作目录：C:\\workspace",
                Optional.of("自定义内容"),
                Optional.of("Skill 内容"),
                Optional.of("记忆内容"));

        String supplement = PromptBuilder.buildTaggedSupplement(context, "计划提醒");

        assertTrue(supplement.startsWith("<mewcode-system-reminder>"));
        assertTrue(supplement.endsWith("</mewcode-system-reminder>"));
        assertTrue(supplement.contains("不是用户消息，不需要直接回复"));
        assertBefore(supplement, "环境信息", "自定义指令");
        assertBefore(supplement, "自定义指令", "已激活的 Skill");
        assertBefore(supplement, "已激活的 Skill", "长期记忆");
        assertBefore(supplement, "长期记忆", "计划模式约束");
    }

    private static void assertBefore(String text, String first, String second) {
        assertTrue(text.indexOf(first) < text.indexOf(second), first + " 应位于 " + second + " 前");
    }
}
