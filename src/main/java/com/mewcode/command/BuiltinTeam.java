package com.mewcode.command;

import com.mewcode.team.Team;
import com.mewcode.team.TeamManager;
import com.mewcode.team.TeammateInfo;

import java.util.Arrays;
import java.util.List;

/** `/team` 的本地查看与人工干预命令。 */
public final class BuiltinTeam {
    private BuiltinTeam() {
    }

    public static void register(CommandRegistry registry, TeamManager manager) {
        if (registry.contains("team")) {
            return;
        }
        registry.register(new Command(
                "team",
                List.of(),
                "管理 Team：list、info、delete、kill",
                Kind.LOCAL,
                false,
                ui -> handle(ui, manager)));
    }

    static void handle(Ui ui, TeamManager manager) throws Exception {
        List<String> arguments = Arrays.stream(ui.commandArguments().strip().split("\\s+"))
                .filter(value -> !value.isBlank())
                .toList();
        if (arguments.isEmpty()) {
            ui.error("用法：/team list|info <name>|delete <name> [--force]|kill <member>");
            return;
        }
        switch (arguments.getFirst()) {
            case "list" -> list(ui, manager, arguments);
            case "info" -> info(ui, manager, arguments);
            case "delete" -> delete(ui, manager, arguments);
            case "kill" -> kill(ui, manager, arguments);
            default -> ui.error("未知 Team 子命令：" + arguments.getFirst());
        }
    }

    private static void list(Ui ui, TeamManager manager, List<String> arguments) {
        if (arguments.size() != 1) {
            ui.error("用法：/team list");
            return;
        }
        List<Team> teams = manager.list();
        if (teams.isEmpty()) {
            ui.println("没有 Team。");
            return;
        }
        for (Team team : teams) {
            long active = team.members().stream().filter(member -> Boolean.TRUE.equals(member.isActive())).count();
            ui.println("%s  backend=%s  members=%d  active=%d  %s".formatted(
                    team.name(),
                    team.backend().wireValue(),
                    team.members().size(),
                    active,
                    team.description()));
        }
    }

    private static void info(Ui ui, TeamManager manager, List<String> arguments) {
        if (arguments.size() != 2) {
            ui.error("用法：/team info <name>");
            return;
        }
        Team team = manager.get(arguments.get(1)).orElse(null);
        if (team == null) {
            ui.error("未找到 Team：" + arguments.get(1));
            return;
        }
        ui.println("%s  backend=%s  %s".formatted(
                team.name(), team.backend().wireValue(), team.description()));
        for (TeammateInfo member : team.members()) {
            ui.println("  %s  id=%s  type=%s  active=%s%s".formatted(
                    member.name(),
                    member.agentId(),
                    member.agentType(),
                    Boolean.TRUE.equals(member.isActive()),
                    member.paneId().isBlank() ? "" : "  pane=" + member.paneId()));
        }
    }

    private static void delete(Ui ui, TeamManager manager, List<String> arguments) throws Exception {
        if (arguments.size() < 2 || arguments.size() > 3
                || (arguments.size() == 3 && !arguments.contains("--force"))) {
            ui.error("用法：/team delete <name> [--force]");
            return;
        }
        manager.delete(arguments.get(1), arguments.contains("--force"));
        ui.println("Team 已删除：" + arguments.get(1));
    }

    private static void kill(Ui ui, TeamManager manager, List<String> arguments) throws Exception {
        if (arguments.size() != 2) {
            ui.error("用法：/team kill <member>");
            return;
        }
        manager.killMember(arguments.get(1));
        ui.println("已停止 Team 成员：" + arguments.get(1));
    }
}
