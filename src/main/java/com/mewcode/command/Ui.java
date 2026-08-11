package com.mewcode.command;

import com.mewcode.hook.HookRule;
import com.mewcode.permission.Mode;

import java.util.List;

/** 命令处理器可使用的最小 UI 能力集合。 */
public interface Ui {
    void println(String text);

    void error(String text);

    Mode mode();

    void setMode(Mode mode);

    void sendPreset(String displayLabel, String userMessage);

    void quit();

    void forceCompact();

    void openResumeMenu();

    void clearAndNewSession();

    long inputTokens();

    long outputTokens();

    int toolCount();

    int memoryCount();

    List<String> memoryFileNames();

    String modelName();

    String workingDirectory();

    String sessionId();

    String sessionPath();

    default String commandArguments() {
        return "";
    }

    default WorktreeAccessor worktreeAccessor() {
        return null;
    }

    default List<String> skillNames() {
        return List.of();
    }

    default List<HookRule> hookRules() {
        return List.of();
    }

    default List<String> hookSources() {
        return List.of();
    }

}
