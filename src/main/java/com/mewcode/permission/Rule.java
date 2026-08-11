package com.mewcode.permission;

/** 一条基于友好工具名和结构化匹配器的权限规则。 */
record Rule(String tool, Matcher matcher, boolean allow, String rawPattern) {
    static Rule parse(String text, boolean allow) throws RuleParseException {
        if (text == null || text.isBlank()) {
            throw new RuleParseException("rule is blank");
        }
        String trimmed = text.trim();
        int open = trimmed.indexOf('(');
        if (open < 0) {
            if (trimmed.indexOf(')') >= 0) {
                throw new RuleParseException("unexpected closing parenthesis");
            }
            return new Rule(trimmed, null, allow, "");
        }
        if (!trimmed.endsWith(")") || open == 0) {
            throw new RuleParseException("expected Tool(pattern)");
        }
        String tool = trimmed.substring(0, open).trim();
        String pattern = trimmed.substring(open + 1, trimmed.length() - 1);
        if (tool.isBlank()) {
            throw new RuleParseException("tool name is blank");
        }
        if (pattern.isEmpty()) {
            return new Rule(tool, null, allow, "");
        }
        try {
            return new Rule(tool, Matchers.compile(pattern, "Bash".equals(tool)), allow, pattern);
        } catch (MatcherCompileException exception) {
            throw new RuleParseException(exception.getMessage(), exception);
        }
    }

    boolean matches(String target) {
        return matcher == null || matcher.matches(target);
    }
}
