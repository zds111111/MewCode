package com.mewcode.command;

import com.mewcode.permission.Mode;
import com.mewcode.prompt.PromptBuilder;

final class BuiltinPrompt {
    static final String REVIEW_DIRECTIVE = "请审查上下文中的代码变更，指出潜在 bug、可读性问题和可简化之处。";

    private BuiltinPrompt() {
    }

    static void execute(Ui ui) {
        ui.setMode(Mode.DEFAULT);
        ui.sendPreset("/do", PromptBuilder.executeDirective());
    }

    static void review(Ui ui) {
        ui.sendPreset("/review", REVIEW_DIRECTIVE);
    }
}
