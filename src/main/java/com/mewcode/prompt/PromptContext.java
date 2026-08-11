package com.mewcode.prompt;

import java.nio.file.Path;
import java.util.Objects;
import java.util.Optional;

/**
 * 每次模型请求附带的运行时提示上下文。
 */
public record PromptContext(
        String environment,
        Optional<String> customInstructions,
        Optional<String> activeSkills,
        Optional<String> longTermMemory) {

    public PromptContext {
        Objects.requireNonNull(environment, "environment");
        customInstructions = normalize(customInstructions);
        activeSkills = normalize(activeSkills);
        longTermMemory = normalize(longTermMemory);
        if (environment.isBlank()) {
            throw new IllegalArgumentException("环境信息不能为空");
        }
    }

    public static PromptContext fromCurrentEnvironment() {
        boolean windows = System.getProperty("os.name", "").toLowerCase().contains("win");
        String shellGuide = windows
                ? """
                当前工作环境是 Windows，bash 工具实际通过 cmd.exe 执行。
                优先使用 dir、type、where 等 Windows 命令；需要复杂管道时使用
                powershell -NoProfile -Command "..."。不要使用 pwd、printf、find、sed 等 Unix 命令。
                """
                : """
                当前工作环境是 Unix 风格 shell，可使用 pwd、find、sed 等标准命令。
                """;
        String directory = Path.of("").toAbsolutePath().normalize().toString();
        return new PromptContext(
                "当前工作目录：%s%n%s".formatted(directory, shellGuide.strip()),
                Optional.empty(),
                Optional.empty(),
                Optional.empty());
    }

    private static Optional<String> normalize(Optional<String> value) {
        Objects.requireNonNull(value, "value");
        return value.map(String::strip).filter(text -> !text.isBlank());
    }
}
