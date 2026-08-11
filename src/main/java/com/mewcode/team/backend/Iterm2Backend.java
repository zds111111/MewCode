package com.mewcode.team.backend;

import com.mewcode.team.BackendType;

import java.io.IOException;
import java.util.List;

/** 通过 iTerm2 的 it2 命令行工具启动和控制 Team 队员。 */
public final class Iterm2Backend implements Backend {
    private final CommandRunner runner;

    public Iterm2Backend() {
        this(Iterm2Backend::runCommand);
    }

    Iterm2Backend(CommandRunner runner) {
        this.runner = runner;
    }

    @Override
    public BackendType type() {
        return BackendType.ITERM2;
    }

    @Override
    public SpawnResult spawn(SpawnRequest request) throws IOException {
        CommandOutput output = runner.run(buildSpawnCommand(request));
        if (output.exitCode() != 0 || output.stdout().isBlank()) {
            throw new IOException("iTerm2 创建队员 pane 失败：" + output.stderr());
        }
        return new SpawnResult(output.stdout().strip(), request.agentId());
    }

    @Override
    public void wake(String paneId, String agentId) throws IOException {
        CommandOutput output = runner.run(List.of("it2", "send-text", "--pane", paneId, ""));
        if (output.exitCode() != 0) {
            throw new IOException("iTerm2 唤醒队员失败：" + output.stderr());
        }
    }

    @Override
    public void kill(String paneId, String agentId) throws IOException {
        if (paneId == null || paneId.isBlank()) {
            return;
        }
        CommandOutput output = runner.run(List.of("it2", "close-pane", "--pane", paneId));
        if (output.exitCode() != 0 && !output.stderr().contains("not found")) {
            throw new IOException("iTerm2 停止队员失败：" + output.stderr());
        }
    }

    static List<String> buildSpawnCommand(SpawnRequest request) {
        return List.of(
                "it2",
                "split",
                "--new-pane",
                "--command",
                TmuxBackend.shellCommand(TmuxBackend.buildMemberCommand(request)));
    }

    private static CommandOutput runCommand(List<String> command) throws IOException {
        Process process = new ProcessBuilder(command).start();
        try {
            int exitCode = process.waitFor();
            return new CommandOutput(
                    exitCode,
                    new String(process.getInputStream().readAllBytes()),
                    new String(process.getErrorStream().readAllBytes()));
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IOException("等待 iTerm2 命令时被中断", exception);
        }
    }

    @FunctionalInterface
    interface CommandRunner {
        CommandOutput run(List<String> command) throws IOException;
    }

    record CommandOutput(int exitCode, String stdout, String stderr) {
        CommandOutput {
            stdout = stdout == null ? "" : stdout;
            stderr = stderr == null ? "" : stderr;
        }
    }
}
