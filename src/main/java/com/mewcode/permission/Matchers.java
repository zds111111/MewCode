package com.mewcode.permission;

import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/** 将配置中的前缀表达式编译为统一的 {@link Matcher}。 */
public final class Matchers {
    private Matchers() {
    }

    /**
     * 解析 {@code =exact}、{@code ~regex}、{@code !inner} 与默认 glob 表达式。
     *
     * @param expression 配置文件中的匹配表达式
     * @param command 是否使用命令通配语义；否则使用路径通配语义
     */
    public static Matcher compile(String expression, boolean command) throws MatcherCompileException {
        if (expression == null || expression.isEmpty()) {
            throw new MatcherCompileException("empty matcher pattern");
        }
        if (expression.startsWith("=")) {
            return new ExactMatcher(expression.substring(1));
        }
        if (expression.startsWith("~")) {
            String source = expression.substring(1);
            try {
                return new RegexMatcher(Pattern.compile(source), source);
            } catch (PatternSyntaxException exception) {
                throw new MatcherCompileException("invalid regex: " + exception.getDescription(), exception);
            }
        }
        if (expression.startsWith("!")) {
            String inner = expression.substring(1);
            if (inner.isEmpty()) {
                throw new MatcherCompileException("not matcher requires an inner matcher");
            }
            return new NotMatcher(compile(inner, command));
        }
        return new GlobMatcher(expression, command);
    }
}
