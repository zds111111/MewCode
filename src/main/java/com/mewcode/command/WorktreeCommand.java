package com.mewcode.command;

import java.util.Arrays;
import java.util.List;

/** `/worktree` 的子命令分发。 */
public final class WorktreeCommand {
    private WorktreeCommand() {
    }

    public static void handle(Ui ui) throws Exception {
        WorktreeAccessor accessor = ui.worktreeAccessor();
        if (accessor == null) {
            ui.error("当前目录未启用 Worktree 管理");
            return;
        }
        List<String> arguments = Arrays.stream(ui.commandArguments().strip().split("\\s+"))
                .filter(value -> !value.isBlank())
                .toList();
        if (arguments.isEmpty()) {
            ui.error("用法：/worktree create|list|enter|exit|remove");
            return;
        }
        switch (arguments.getFirst()) {
            case "create" -> create(ui, accessor, arguments);
            case "list" -> list(ui, accessor, arguments);
            case "enter" -> enter(ui, accessor, arguments);
            case "exit" -> exit(ui, accessor, arguments);
            case "remove" -> remove(ui, accessor, arguments);
            default -> ui.error("未知 Worktree 子命令：" + arguments.getFirst());
        }
    }

    private static void create(Ui ui, WorktreeAccessor accessor, List<String> arguments) throws Exception {
        if (arguments.size() != 2) {
            ui.error("用法：/worktree create <slug>");
            return;
        }
        WorktreeAccessor.CreateResult result = accessor.create(arguments.get(1));
        ui.println("Worktree 已创建：%s（分支 %s）".formatted(result.path(), result.branch()));
    }

    private static void list(Ui ui, WorktreeAccessor accessor, List<String> arguments) {
        if (arguments.size() != 1) {
            ui.error("用法：/worktree list");
            return;
        }
        List<WorktreeAccessor.WorktreeSummary> worktrees = accessor.list();
        if (worktrees.isEmpty()) {
            ui.println("没有 Worktree。");
            return;
        }
        worktrees.forEach(worktree -> ui.println("%s  %s  %s%s%s".formatted(
                worktree.name(),
                worktree.path(),
                worktree.branch(),
                worktree.active() ? "  [active]" : "",
                worktree.manual() ? "  [manual]" : "")));
    }

    private static void enter(Ui ui, WorktreeAccessor accessor, List<String> arguments) throws Exception {
        if (arguments.size() != 2) {
            ui.error("用法：/worktree enter <slug>");
            return;
        }
        ui.println("已进入 %s：%s".formatted(arguments.get(1), accessor.enter(arguments.get(1))));
    }

    private static void exit(Ui ui, WorktreeAccessor accessor, List<String> arguments) throws Exception {
        boolean remove = arguments.contains("--remove");
        boolean discard = arguments.contains("--discard");
        if (arguments.stream().anyMatch(argument -> !argument.equals("exit")
                && !argument.equals("--remove") && !argument.equals("--discard"))) {
            ui.error("用法：/worktree exit [--remove] [--discard]");
            return;
        }
        accessor.exit(remove, discard);
        ui.println(remove ? "已退出并删除 Worktree。" : "已退出 Worktree。");
    }

    private static void remove(Ui ui, WorktreeAccessor accessor, List<String> arguments) throws Exception {
        if (arguments.size() < 2 || arguments.size() > 3
                || (arguments.size() == 3 && !arguments.get(2).equals("--discard"))) {
            ui.error("用法：/worktree remove <slug> [--discard]");
            return;
        }
        accessor.remove(arguments.get(1), arguments.contains("--discard"));
        ui.println("Worktree 已删除：" + arguments.get(1));
    }
}
