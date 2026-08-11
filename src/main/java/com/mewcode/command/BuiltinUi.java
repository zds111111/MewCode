package com.mewcode.command;

import com.mewcode.permission.Mode;

final class BuiltinUi {
    private BuiltinUi() {
    }

    static void exit(Ui ui) {
        ui.quit();
    }

    static void plan(Ui ui) {
        ui.setMode(Mode.PLAN);
        ui.println("已进入计划模式（仅可使用只读工具）。");
    }

    static void compact(Ui ui) {
        ui.forceCompact();
    }

    static void resume(Ui ui) {
        ui.openResumeMenu();
    }

    static void clear(Ui ui) {
        ui.clearAndNewSession();
    }
}
