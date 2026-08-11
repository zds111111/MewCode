package com.mewcode.tool;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CalculatorToolTest {
    private final CalculatorTool tool = new CalculatorTool();

    @Test
    void calculatesPrecedenceParenthesesAndUnarySigns() {
        assertEquals("60", execute("(12 + 3) * 4").content());
        assertEquals("-4", execute("-(2 + 2)").content());
        assertEquals("0.5", execute("1 / 2").content());
    }

    @Test
    void returnsErrorsForInvalidExpressions() {
        assertError("");
        assertError("1 / 0");
        assertError("(1 + 2");
        assertError("1 + hello");
    }

    private ToolExecutionResult execute(String expression) {
        return tool.execute(ToolSupport.JSON.createObjectNode().put("expression", expression));
    }

    private void assertError(String expression) {
        ToolExecutionResult result = execute(expression);
        assertTrue(result.isError(), result.content());
        assertFalse(result.content().isBlank());
    }
}
