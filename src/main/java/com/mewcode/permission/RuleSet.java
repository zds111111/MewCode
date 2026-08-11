package com.mewcode.permission;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/** 单一配置层的规则集合，同层中 deny 永远优先。 */
final class RuleSet {
    private final List<Rule> allow;
    private final List<Rule> deny;

    RuleSet(List<Rule> allow, List<Rule> deny) {
        this.allow = new ArrayList<>(allow);
        this.deny = new ArrayList<>(deny);
    }

    Optional<Decision> match(String friendly, String target) {
        if (matches(deny, friendly, target)) {
            return Optional.of(Decision.DENY);
        }
        if (matches(allow, friendly, target)) {
            return Optional.of(Decision.ALLOW);
        }
        return Optional.empty();
    }

    void addAllow(Rule rule) {
        if (!allow.contains(rule)) {
            allow.add(rule);
        }
    }

    private static boolean matches(List<Rule> rules, String friendly, String target) {
        return rules.stream().anyMatch(rule -> matchesTool(rule.tool(), friendly)
                && rule.matches(target));
    }

    private static boolean matchesTool(String ruleTool, String friendly) {
        return ruleTool.equals(friendly)
                || (friendly.startsWith("mcp__") && GlobMatch.matchCommand(ruleTool, friendly));
    }
}
