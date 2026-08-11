package com.mewcode.permission;

import java.util.List;
import java.util.regex.Pattern;

/**
 * 内置危险命令黑名单。
 *
 * <p>该名单是启发式防线，不承诺穷尽所有危险命令；它不可由配置或权限模式关闭。</p>
 */
final class Blacklist {
    private static final List<Pattern> PATTERNS = List.of(
            Pattern.compile("(?i)\\brm\\s+-[a-z]*[rf][a-z]*\\s+(?:/|/\\*|~|\\$HOME)(?:\\s|$)"),
            Pattern.compile("(?i)\\brm\\s+-[a-z]*[fr][a-z]*\\s+(?:/|/\\*|~|\\$HOME)(?:\\s|$)"),
            Pattern.compile("(?s):\\s*\\(\\s*\\)\\s*\\{.*\\|.*&\\s*;?\\s*\\}"),
            Pattern.compile("(?i)\\bdd\\b[^\\n]*\\bof\\s*=\\s*/dev/(?:sd[a-z]*|hd[a-z]*|nvme\\d+n\\d+|disk\\d*)"),
            Pattern.compile("(?i)\\bmkfs(?:\\.[a-z0-9]+)?\\b"),
            Pattern.compile("(?i)(?:>|>>|1>)\\s*/dev/(?:sd[a-z]*|hd[a-z]*|nvme\\d+n\\d+|disk\\d*)"),
            Pattern.compile("(?i)\\bchmod\\s+-R\\s+(?:0?777|0?666)\\s+/(?:\\s|$)")
    );

    private Blacklist() {
    }

    static boolean hitsBlacklist(String command) {
        if (command == null || command.isBlank()) {
            return false;
        }
        return PATTERNS.stream().anyMatch(pattern -> pattern.matcher(command).find());
    }
}
