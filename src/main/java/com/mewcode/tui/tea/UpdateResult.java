package com.mewcode.tui.tea;

public record UpdateResult(Model model, Command command) {
    public static UpdateResult unchanged(Model model) {
        return new UpdateResult(model, Command.none());
    }
}
