package com.mewcode.tui;

import com.mewcode.command.Command;
import com.mewcode.command.CommandRegistry;
import com.mewcode.tui.tea.Style;

import java.util.List;

/** 输入框下方显示的斜杠命令补全菜单。 */
public final class CompletionMenu {
    static final int MAX_VISIBLE_ROWS = 8;

    private List<Command> items = List.of();
    private int cursor;
    private int offset;
    private boolean active;

    public void update(String input, CommandRegistry registry) {
        if (input == null || !input.startsWith("/") || input.indexOf('\n') >= 0 || input.indexOf('\r') >= 0) {
            hide();
            return;
        }
        active = true;
        items = registry.prefixMatch(input);
        if (items.isEmpty()) {
            cursor = 0;
            offset = 0;
            return;
        }
        cursor = Math.min(cursor, items.size() - 1);
        ensureVisible();
    }

    public void hide() {
        active = false;
        items = List.of();
        cursor = 0;
        offset = 0;
    }

    public boolean active() {
        return active;
    }

    public Command selected() {
        return items.isEmpty() ? null : items.get(cursor);
    }

    public void moveUp() {
        if (items.isEmpty()) {
            return;
        }
        cursor = Math.floorMod(cursor - 1, items.size());
        ensureVisible();
    }

    public void moveDown() {
        if (items.isEmpty()) {
            return;
        }
        cursor = Math.floorMod(cursor + 1, items.size());
        ensureVisible();
    }

    public String render(int width) {
        if (!active) {
            return "";
        }
        if (items.isEmpty()) {
            return Styles.MUTED + "  无匹配" + Style.RESET + "\n";
        }
        int nameWidth = items.stream().mapToInt(item -> item.name().length() + 1).max().orElse(1);
        int end = Math.min(items.size(), offset + MAX_VISIBLE_ROWS);
        StringBuilder menu = new StringBuilder();
        for (int index = offset; index < end; index++) {
            Command item = items.get(index);
            boolean selected = index == cursor;
            menu.append(selected ? Styles.ASSISTANT + "❯ " : "  ")
                    .append(("%-" + nameWidth + "s  %s").formatted("/" + item.name(), item.description()));
            if (selected) {
                menu.append(Style.RESET);
            }
            menu.append('\n');
        }
        return menu.toString();
    }

    private void ensureVisible() {
        if (cursor < offset) {
            offset = cursor;
        } else if (cursor >= offset + MAX_VISIBLE_ROWS) {
            offset = cursor - MAX_VISIBLE_ROWS + 1;
        }
    }
}
