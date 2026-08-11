package com.mewcode.hook;

import com.mewcode.permission.ExactMatcher;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HookEngineTest {
    @Test
    void dispatchesPromptRulesInDeclarationOrderAndHonorsOnlyOnce() {
        HookRule first = prompt("first", Event.SESSION_START, true, "one");
        HookRule second = prompt("second", Event.SESSION_START, false, "two");
        HookEngine engine = new HookEngine(List.of(first, second), List.of(), new HookExecutor());

        DispatchResult initial = engine.dispatch(Event.SESSION_START, new Payload(Map.of()));
        DispatchResult repeated = engine.dispatch(Event.SESSION_START, new Payload(Map.of()));
        engine.resetForNewSession();
        DispatchResult reset = engine.dispatch(Event.SESSION_START, new Payload(Map.of()));

        assertEquals(List.of("one", "two"), initial.injectedPrompts());
        assertEquals(List.of("two"), repeated.injectedPrompts());
        assertEquals(List.of("one", "two"), reset.injectedPrompts());
    }

    @Test
    void stopsAtTheFirstBlockingShellRule() {
        HookRule block = new HookRule(
                "block",
                Event.PRE_TOOL_USE,
                new Condition(CombineMode.ALL_OF, List.of(new AtomCondition("tool_name", new ExactMatcher("write_file")))),
                new Action.Shell(blockCommand()),
                false,
                false,
                Duration.ofSeconds(2),
                "test");
        HookRule laterPrompt = prompt("later", Event.PRE_TOOL_USE, false, "must not run");
        HookEngine engine = new HookEngine(List.of(block, laterPrompt), List.of(), new HookExecutor());

        DispatchResult result = engine.dispatch(Event.PRE_TOOL_USE, new Payload(Map.of("tool_name", "write_file")));

        assertTrue(result.blocked());
        assertEquals("block", result.blockingHookName());
        assertTrue(result.reason().contains("blocked"));
        assertTrue(result.injectedPrompts().isEmpty());
    }

    @Test
    void ignoresABlockingSignalForNonBlockingEvents() {
        HookRule rule = new HookRule(
                "non-blocking-shell",
                Event.POST_TOOL_USE,
                null,
                new Action.Shell(blockCommand()),
                false,
                false,
                Duration.ofSeconds(2),
                "test");
        DispatchResult result = new HookEngine(List.of(rule), List.of(), new HookExecutor())
                .dispatch(Event.POST_TOOL_USE, new Payload(Map.of()));

        assertFalse(result.blocked());
    }

    @Test
    void evaluatesNestedPayloadFields() {
        Condition condition = new Condition(
                CombineMode.ALL_OF,
                List.of(new AtomCondition("tool_input.path", new ExactMatcher("src/Main.java"))));
        assertTrue(ConditionEvaluator.evaluate(
                condition,
                new Payload(Map.of("tool_input", Map.of("path", "src/Main.java")))));
    }

    private static HookRule prompt(String name, Event event, boolean onlyOnce, String text) {
        return new HookRule(
                name,
                event,
                null,
                new Action.Prompt(text),
                onlyOnce,
                false,
                Duration.ofSeconds(1),
                "test");
    }

    private static String blockCommand() {
        return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win")
                ? "echo blocked 1>&2 & exit /b 2"
                : "echo blocked >&2; exit 2";
    }
}
