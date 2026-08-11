package com.mewcode.prompt;

import java.util.Objects;
import java.util.Optional;

/**
 * 保存一个终端会话内的运行时提示状态。
 */
public final class PromptSession {
    private volatile PromptContext context;
    private boolean planModeActive;
    private int planRequestCount;

    public PromptSession() {
        this(PromptContext.fromCurrentEnvironment());
    }

    public PromptSession(PromptContext context) {
        this.context = Objects.requireNonNull(context, "context");
    }

    public void enterPlanMode() {
        planModeActive = true;
        planRequestCount = 0;
    }

    public void exitPlanMode() {
        planModeActive = false;
        planRequestCount = 0;
    }

    public void setCustomInstructions(String instructions) {
        PromptContext current = context;
        context = new PromptContext(
                current.environment(),
                Optional.ofNullable(instructions),
                current.activeSkills(),
                current.longTermMemory());
    }

    public void setLongTermMemory(String memory) {
        PromptContext current = context;
        context = new PromptContext(
                current.environment(),
                current.customInstructions(),
                current.activeSkills(),
                Optional.ofNullable(memory));
    }

    /** 设置仅在当前任务内生效的已激活 Skill 正文。 */
    public void setTaskSkills(String activeSkills) {
        PromptContext current = context;
        context = new PromptContext(
                current.environment(),
                current.customInstructions(),
                Optional.ofNullable(activeSkills),
                current.longTermMemory());
    }

    /** 清理当前任务结束后不应继续保留的 Skill 上下文。 */
    public void clearTaskSkills() {
        PromptContext current = context;
        context = new PromptContext(
                current.environment(),
                current.customInstructions(),
                Optional.empty(),
                current.longTermMemory());
    }

    public String nextSupplement(boolean planMode) {
        PromptContext current = context;
        if (!planMode) {
            return PromptBuilder.buildTaggedSupplement(current, "");
        }
        if (!planModeActive) {
            enterPlanMode();
        }
        planRequestCount++;
        String directive = planRequestCount % 5 == 1
                ? PromptBuilder.fullPlanModeDirective()
                : PromptBuilder.briefPlanModeDirective();
        return PromptBuilder.buildTaggedSupplement(current, directive);
    }
}
