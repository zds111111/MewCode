package com.mewcode.coordinator;

import com.mewcode.config.AppConfig;

import java.util.List;
import java.util.Locale;

/** Coordinator Mode 的双锁开关、工具白名单和系统提示。 */
public final class Coordinator {
    public static final List<String> ALLOWED_TOOLS = List.of(
            "Agent",
            "TeamCreate",
            "TeamDelete",
            "TaskCreate",
            "TaskGet",
            "TaskList",
            "TaskUpdate",
            "SendMessage",
            "read_file",
            "glob",
            "grep",
            "bash");

    private static final String SYSTEM_PROMPT_SUFFIX = """
            <coordinator-mode>
            你是团队协调者，按 Research、Synthesis、Implementation、Verification 四个阶段工作。
            派出队员或发送消息后，立刻停止自行探索，等待队员汇报；不要用 TaskList 或 sleep 轮询凑时间。
            Research 阶段首次定位目标、Synthesis 阶段阅读队员报告、Verification 阶段执行 git diff、git status、
            git merge 等收敛操作时，才可自行使用读类工具或 Bash。
            需要修改代码时优先委派给队员；收到结果后整合、验证并向用户报告。
            </coordinator-mode>
            """;

    private Coordinator() {
    }

    public static boolean isEnabled(AppConfig config) {
        return isEnabled(config, System.getenv("MEWCODE_COORDINATOR_MODE"));
    }

    static boolean isEnabled(AppConfig config, String environmentValue) {
        return config != null && config.features().coordinatorMode() && envTruthy(environmentValue);
    }

    public static List<String> allowedTools() {
        return ALLOWED_TOOLS;
    }

    public static String systemPromptSuffix() {
        return SYSTEM_PROMPT_SUFFIX;
    }

    static boolean envTruthy(String value) {
        if (value == null) {
            return false;
        }
        return switch (value.strip().toLowerCase(Locale.ROOT)) {
            case "1", "true", "yes" -> true;
            default -> false;
        };
    }
}
