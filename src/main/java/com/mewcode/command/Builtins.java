package com.mewcode.command;

import java.util.List;

/** 注册 MewCode 自带的全部命令。 */
public final class Builtins {
    private Builtins() {
    }

    public static void registerAll(CommandRegistry registry) {
        registry.register(new Command(
                "clear", List.of(), "清空当前会话并开启新会话", Kind.UI, false, BuiltinUi::clear));
        registry.register(new Command(
                "compact", List.of(), "手动压缩当前上下文", Kind.UI, false, BuiltinUi::compact));
        registry.register(new Command(
                "do", List.of(), "退出计划模式并开始执行", Kind.PROMPT, false, BuiltinPrompt::execute));
        registry.register(new Command(
                "exit", List.of(), "退出 MewCode", Kind.UI, false, BuiltinUi::exit));
        registry.register(new Command(
                "help", List.of(), "查看可用命令", Kind.LOCAL, false, ui -> BuiltinLocal.help(registry, ui)));
        registry.register(new Command(
                "hooks", List.of(), "查看已加载的 Hook", Kind.LOCAL, false, BuiltinLocal::hooks));
        registry.register(new Command(
                "memory", List.of(), "查看已加载的记忆文件", Kind.LOCAL, false, BuiltinLocal::memory));
        registry.register(new Command(
                "permission", List.of(), "查看当前权限模式", Kind.LOCAL, false, BuiltinLocal::permission));
        registry.register(new Command(
                "plan", List.of(), "切换到计划模式", Kind.UI, false, BuiltinUi::plan));
        registry.register(new Command(
                "resume", List.of(), "恢复历史会话", Kind.UI, false, BuiltinUi::resume));
        registry.register(new Command(
                "review", List.of(), "请求代码审查", Kind.PROMPT, false, BuiltinPrompt::review));
        registry.register(new Command(
                "session", List.of(), "查看当前会话信息", Kind.LOCAL, false, BuiltinLocal::session));
        registry.register(new Command(
                "skills", List.of(), "查看已加载的 Skills", Kind.LOCAL, false, BuiltinLocal::skills));
        registry.register(new Command(
                "status", List.of(), "查看运行状态", Kind.LOCAL, false, BuiltinLocal::status));
        registry.register(new Command(
                "worktree", List.of(), "管理隔离的 Git Worktree", Kind.LOCAL, false, WorktreeCommand::handle));
    }
}
