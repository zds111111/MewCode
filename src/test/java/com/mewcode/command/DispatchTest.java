package com.mewcode.command;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DispatchTest {
    @Test
    void identifiesOnlySlashInputsAsCommands() {
        assertFalse(Dispatch.parse("").slashInput());
        assertFalse(Dispatch.parse("   ").slashInput());
        assertFalse(Dispatch.parse("hello").slashInput());
        assertTrue(Dispatch.parse("/").slashInput());
    }

    @Test
    void normalizesNamesSeparatesArgumentsAndRejectsMultilineInput() {
        assertEquals("help", Dispatch.parse("/Help").name());
        assertEquals("help", Dispatch.parse("/help extra").name());
        assertEquals("extra", Dispatch.parse("/help extra").arguments());
        assertEquals("", Dispatch.parse("/help\nnext").name());
        assertEquals("", Dispatch.parse("/ /help").name());
    }
}
