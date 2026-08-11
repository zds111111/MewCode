package com.mewcode.tool;

import com.fasterxml.jackson.databind.JsonNode;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.List;
import java.util.Map;

/** 仅支持四则运算和括号的本地计算器，不执行脚本或命令。 */
final class CalculatorTool implements Tool {
    @Override
    public String name() {
        return "calculator";
    }

    @Override
    public String description() {
        return "计算一个四则运算表达式。支持加减乘除、括号、小数和一元正负号，不执行脚本或命令。";
    }

    @Override
    public Map<String, Object> schema() {
        return ToolSupport.objectSchema(Map.of("expression", "要计算的数学表达式，例如：(12 + 3) * 4"), List.of("expression"));
    }

    @Override
    public boolean readOnly() {
        return true;
    }

    @Override
    public ToolExecutionResult execute(JsonNode arguments) {
        try {
            String expression = ToolSupport.requiredText(arguments, "expression");
            BigDecimal result = new Parser(expression).parse();
            return ToolExecutionResult.ok(result.stripTrailingZeros().toPlainString());
        } catch (IllegalArgumentException exception) {
            return ToolExecutionResult.error("计算失败：" + exception.getMessage());
        } catch (ArithmeticException exception) {
            return ToolExecutionResult.error("计算失败：" + exception.getMessage());
        }
    }

    private static final class Parser {
        private final String input;
        private int index;

        private Parser(String input) {
            this.input = input;
        }

        private BigDecimal parse() {
            skipWhitespace();
            if (index == input.length()) {
                throw error("表达式不能为空");
            }
            BigDecimal result = expression();
            skipWhitespace();
            if (index != input.length()) {
                throw error("存在无法识别的字符 '" + input.charAt(index) + "'");
            }
            return result;
        }

        private BigDecimal expression() {
            BigDecimal value = term();
            while (true) {
                if (consume('+')) {
                    value = value.add(term());
                } else if (consume('-')) {
                    value = value.subtract(term());
                } else {
                    return value;
                }
            }
        }

        private BigDecimal term() {
            BigDecimal value = factor();
            while (true) {
                if (consume('*')) {
                    value = value.multiply(factor());
                } else if (consume('/')) {
                    BigDecimal divisor = factor();
                    if (divisor.compareTo(BigDecimal.ZERO) == 0) {
                        throw error("不能除以零");
                    }
                    value = value.divide(divisor, MathContext.DECIMAL128);
                } else {
                    return value;
                }
            }
        }

        private BigDecimal factor() {
            if (consume('+')) {
                return factor();
            }
            if (consume('-')) {
                return factor().negate();
            }
            if (consume('(')) {
                BigDecimal value = expression();
                if (!consume(')')) {
                    throw error("缺少右括号");
                }
                return value;
            }
            return number();
        }

        private BigDecimal number() {
            skipWhitespace();
            int start = index;
            boolean hasDigit = false;
            while (index < input.length() && Character.isDigit(input.charAt(index))) {
                index++;
                hasDigit = true;
            }
            if (index < input.length() && input.charAt(index) == '.') {
                index++;
                while (index < input.length() && Character.isDigit(input.charAt(index))) {
                    index++;
                    hasDigit = true;
                }
            }
            if (!hasDigit) {
                throw error("此处需要数字");
            }
            try {
                return new BigDecimal(input.substring(start, index));
            } catch (NumberFormatException exception) {
                throw error("数字格式无效");
            }
        }

        private boolean consume(char expected) {
            skipWhitespace();
            if (index < input.length() && input.charAt(index) == expected) {
                index++;
                return true;
            }
            return false;
        }

        private void skipWhitespace() {
            while (index < input.length() && Character.isWhitespace(input.charAt(index))) {
                index++;
            }
        }

        private IllegalArgumentException error(String message) {
            return new IllegalArgumentException(message + "（位置 " + (index + 1) + "）");
        }
    }
}
