package com.mewcode.permission;

import java.util.regex.Pattern;

/** 与原权限规则一致的 glob 匹配实现。 */
final class GlobMatch {
    private GlobMatch() {
    }

    static boolean matchCommand(String glob, String target) {
        return Pattern.matches(commandGlobRegex(glob), normalize(target));
    }

    static boolean matchPath(String glob, String target) {
        return Pattern.matches(pathGlobRegex(glob), normalize(target));
    }

    private static String normalize(String value) {
        return value == null ? "" : value.replace('\\', '/');
    }

    private static String commandGlobRegex(String glob) {
        StringBuilder regex = new StringBuilder("^");
        for (int index = 0; index < glob.length(); index++) {
            char current = glob.charAt(index);
            if (current == '\\' && index + 1 < glob.length()) {
                appendQuoted(regex, glob.charAt(++index));
            } else if (current == '*') {
                while (index + 1 < glob.length() && glob.charAt(index + 1) == '*') {
                    index++;
                }
                regex.append(".*");
            } else {
                appendQuoted(regex, current);
            }
        }
        return regex.append('$').toString();
    }

    private static String pathGlobRegex(String glob) {
        StringBuilder regex = new StringBuilder("^");
        for (int index = 0; index < glob.length(); index++) {
            char current = glob.charAt(index);
            if (current == '\\' && index + 1 < glob.length()) {
                appendQuoted(regex, glob.charAt(++index));
            } else if (current == '*') {
                boolean doubleStar = index + 1 < glob.length() && glob.charAt(index + 1) == '*';
                if (doubleStar) {
                    index++;
                    if (index + 1 < glob.length() && glob.charAt(index + 1) == '/') {
                        index++;
                        regex.append("(?:.*/)?");
                    } else {
                        regex.append(".*");
                    }
                } else {
                    regex.append("[^/]*");
                }
            } else if (current == '?') {
                regex.append("[^/]");
            } else {
                appendQuoted(regex, current);
            }
        }
        return regex.append('$').toString();
    }

    private static void appendQuoted(StringBuilder target, char character) {
        if ("\\.^$|?*+()[]{}".indexOf(character) >= 0) {
            target.append('\\');
        }
        target.append(character);
    }
}
