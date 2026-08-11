package com.mewcode.team.backend;

import com.mewcode.team.BackendType;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** 通过 tmux pane 启动和控制 Team 队员。 */
public final class TmuxBackend implements Backend {
    private final CommandRunner runner;
    private final boolean insideTmux;

    public TmuxBackend() {
        this(TmuxBackend::runCommand, System.getenv("TMUX") != null);
    }

    TmuxBackend(CommandRunner runner) {
        this(runner, true);
    }

    TmuxBackend(CommandRunner runner, boolean insideTmux) {
        this.runner = runner;
        this.insideTmux = insideTmux;
    }

    @Override
    public BackendType type() {
        return BackendType.TMUX;
    }

    @Override
    public SpawnResult spawn(SpawnRequest request) throws IOException {
        CommandOutput output = runner.run(buildSpawnCommand(request, insideTmux));
        if (output.exitCode() != 0 || output.stdout().isBlank()) {
            throw new IOException("tmux 创建队员 pane 失败：" + output.stderr());
        }
        return new SpawnResult(output.stdout().strip(), request.agentId());
    }

    @Override
    public void wake(String paneId, String agentId) throws IOException {
        CommandOutput output = runner.run(List.of("tmux", "send-keys", "-t", paneId, "", "Enter"));
        if (output.exitCode() != 0) {
            throw new IOException("tmux 唤醒队员失败：" + output.stderr());
        }
    }

    @Override
    public void kill(String paneId, String agentId) throws IOException {
        if (paneId == null || paneId.isBlank()) {
            return;
        }
        CommandOutput output = runner.run(List.of("tmux", "kill-pane", "-t", paneId));
        if (output.exitCode() != 0 && !output.stderr().contains("can't find pane")) {
            throw new IOException("tmux 停止队员失败：" + output.stderr());
        }
    }

    static List<String> buildSpawnCommand(SpawnRequest request) {
        return buildSpawnCommand(request, true);
    }

    static List<String> buildSpawnCommand(SpawnRequest request, boolean insideTmux) {
        List<String> command = new ArrayList<>(List.of(
                "tmux",
                insideTmux ? "split-window" : "new-session",
                "-h",
                "-P"));
        if (!insideTmux) {
            command.remove("-h");
            command.add(2, "-d");
        }
        command.add(shellCommand(buildMemberCommand(request)));
        return List.copyOf(command);
    }

    static List<String> buildMemberCommand(SpawnRequest request) {
        List<String> command = new ArrayList<>(List.of(
                "mewcode",
                "--team-member",
                "--team", request.teamName(),
                "--member", request.memberName(),
                "--agent-id", request.agentId(),
                "--session-dir", request.sessionDir(),
                "--worktree", request.worktreePath()));
        if (request.agentType() != null && !request.agentType().isBlank()) {
            command.addAll(List.of("--agent-type", request.agentType()));
        }
        if (request.model() != null && !request.model().isBlank()) {
            command.addAll(List.of("--model", request.model()));
        }
        if (request.planModeRequired()) {
            command.add("--plan-mode");
        }
        return List.copyOf(command);
    }

    static String shellCommand(List<String> command) {
        return command.stream()
                .map(argument -> "'" + argument.replace("'", "'\"'\"'") + "'")
                .collect(java.util.stream.Collectors.joining(" "));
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
            throw new IOException("等待 tmux 命令时被中断", exception);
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
