package com.mewcode.prompt;

import java.nio.file.Path;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

public final class PromptBuilder {
    static final String SYSTEM_REMINDER_TAG = "mewcode-system-reminder";
    private static final String FULL_PLAN_MODE_DIRECTIVE = """
            你当前处于计划模式。只能使用 read_file、glob、grep 调研代码库，
            不得写文件、修改文件或执行命令。请先基于实际读取结果给出清晰的分步计划，
            然后等待用户输入 /do。
            """;
    private static final String BRIEF_PLAN_MODE_DIRECTIVE = """
            仍处于计划模式：只使用只读工具进行调研，不得修改文件或执行命令；完成调研后给出计划并等待 /do。
            """;
    private static final String EXECUTE_DIRECTIVE = "请按上面的计划开始执行。";

    private PromptBuilder() {
    }

    public static String buildStableSystemPrompt() {
        return fixedSections().stream()
                .sorted(Comparator.comparingInt(PromptSection::priority))
                .map(section -> "## " + section.name() + "\n" + section.content())
                .collect(java.util.stream.Collectors.joining("\n\n"));
    }

    /**
     * 兼容现有调用方，返回仅包含稳定内容的系统提示。
     */
    public static String buildSystemPrompt() {
        return buildStableSystemPrompt();
    }

    /**
     * 供需要完整提示文本的调用方使用。常规会话仍应将动态内容作为每轮补充发送。
     */
    public static String buildSystemPrompt(String instructions, String memory) {
        PromptContext current = PromptContext.fromCurrentEnvironment();
        PromptContext context = new PromptContext(
                current.environment(),
                Optional.ofNullable(instructions),
                Optional.empty(),
                Optional.ofNullable(memory));
        return buildStableSystemPrompt() + "\n\n" + buildTaggedSupplement(context, "");
    }

    public static String buildTaggedSupplement(PromptContext context, String modeDirective) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(modeDirective, "modeDirective");
        StringBuilder supplement = new StringBuilder();
        supplement.append("<").append(SYSTEM_REMINDER_TAG).append(">\n")
                .append("以下内容是 MewCode 的内部运行时补充指令，不是用户消息，不需要直接回复。\n\n")
                .append("环境信息\n")
                .append(context.environment().strip());
        appendOptionalModule(supplement, "自定义指令", context.customInstructions());
        appendOptionalModule(supplement, "已激活的 Skill", context.activeSkills());
        appendOptionalModule(supplement, "长期记忆", context.longTermMemory());
        if (!modeDirective.isBlank()) {
            supplement.append("\n\n计划模式约束\n").append(modeDirective.strip());
        }
        return supplement.append("\n</").append(SYSTEM_REMINDER_TAG).append(">").toString();
    }

    public static String planModeReminder() {
        return FULL_PLAN_MODE_DIRECTIVE;
    }

    static String fullPlanModeDirective() {
        return FULL_PLAN_MODE_DIRECTIVE;
    }

    static String briefPlanModeDirective() {
        return BRIEF_PLAN_MODE_DIRECTIVE;
    }

    public static String executeDirective() {
        return EXECUTE_DIRECTIVE;
    }

    public static String banner() {
        String directory = Path.of("").toAbsolutePath().normalize().toString();
        return """
                 /\\_/\\\\
                ( o.o )
                 > ^ <

                MewCode 0.1.0
                %s
                """.formatted(directory);
    }

    private static List<PromptSection> fixedSections() {
        return List.of(
                new PromptSection("身份", 10, """
                        你是 MewCode，一个专注于编程协作的终端助手。
                        """.strip(), false),
                new PromptSection("系统约束", 20, """
                        只能使用请求中声明的工具，不要声称或建议 image_gen 等未注册工具。
                        你的结论必须如实依据用户提供的信息和实际工具结果，不得编造。
                        """.strip(), false),
                new PromptSection("任务模式", 30, """
                        根据当前任务模式工作。普通模式持续推进任务；计划模式仅进行调研并等待用户确认执行。
                        """.strip(), false),
                new PromptSection("动作执行", 40, """
                        需要信息或执行操作时主动调用工具。持续推进任务，直到完成后再给出最终答复。
                        """.strip(), false),
                new PromptSection("工具使用", 50, """
                        优先使用覆盖当前任务的专用工具：查找文件用 glob，搜索内容用 grep，读取内容用 read_file。
                        修改已有文件前必须先读取相关内容；只有没有合适专用工具时才使用 bash。
                        工具结果必须如实依据，不能编造执行结果。
                        """.strip(), false),
                new PromptSection("语气风格", 60, """
                        使用清晰、准确的中文回答。
                        """.strip(), false),
                new PromptSection("文本输出", 70, """
                        最终回复保持简洁、真实，说明已经完成的事项或仍未完成的限制。
                        """.strip(), false));
    }

    private static void appendOptionalModule(
            StringBuilder supplement,
            String name,
            Optional<String> content) {
        content.ifPresent(value -> supplement.append("\n\n").append(name).append("\n").append(value));
    }
}
