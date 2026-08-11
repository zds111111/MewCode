package com.mewcode.worktree;

import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.regex.Pattern;

/** 临时 SubAgent Worktree 的命名规则。 */
public final class WorktreeNaming {
    public static final Pattern EPHEMERAL_PATTERN = Pattern.compile("^agent-a[0-9a-f]{7}$");
    private static final SecureRandom RANDOM = new SecureRandom();

    private WorktreeNaming() {
    }

    public static String randomAgentName() {
        byte[] random = new byte[4];
        RANDOM.nextBytes(random);
        return "agent-a" + HexFormat.of().formatHex(random).substring(0, 7);
    }
}
