package com.mewcode.tui;

import com.mewcode.command.Builtins;
import com.mewcode.command.CommandRegistry;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CompletionMenuTest {
    @Test
    void filtersAndNavigatesVisibleCommands() {
        CommandRegistry registry = new CommandRegistry();
        Builtins.registerAll(registry);
        CompletionMenu menu = new CompletionMenu();

        menu.update("/", registry);
        assertTrue(menu.active());
        assertEquals("clear", menu.selected().name());
        assertTrue(menu.render(80).contains("/hooks"));

        menu.update("/s", registry);
        assertEquals("session", menu.selected().name());
        menu.moveDown();
        assertEquals("skills", menu.selected().name());
        menu.moveDown();
        assertEquals("status", menu.selected().name());
        menu.moveUp();
        assertEquals("skills", menu.selected().name());
    }

    @Test
    void closesForNonSlashAndShowsEmptyStateForZeroMatches() {
        CommandRegistry registry = new CommandRegistry();
        Builtins.registerAll(registry);
        CompletionMenu menu = new CompletionMenu();

        menu.update("/zz", registry);
        assertTrue(menu.active());
        assertNull(menu.selected());
        assertTrue(menu.render(80).contains("无匹配"));

        menu.update("hello", registry);
        assertFalse(menu.active());
        menu.update("/x\n", registry);
        assertFalse(menu.active());
    }
}
