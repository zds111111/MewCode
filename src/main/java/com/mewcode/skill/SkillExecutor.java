package com.mewcode.skill;

import com.mewcode.conversation.Message;

import java.util.List;
import java.util.Objects;

/**
 * 执行 inline 与 fork Skill 的无状态协调器。
 */
public final class SkillExecutor {
    static final int FORK_RECENT_COUNT = 5;

    public String executeInline(SkillCatalog.Skill skill, String arguments, SkillHost host) {
        Objects.requireNonNull(skill, "skill");
        Objects.requireNonNull(host, "host");
        String body = substituteArguments(skill.promptBody(), arguments);
        host.activateSkill(skill.meta().name(), body);
        host.recordSkillInvocation(skill.meta().name(), body);
        return body;
    }

    public String executeFork(SkillCatalog.Skill skill, String arguments, SkillForkHost host) {
        Objects.requireNonNull(skill, "skill");
        Objects.requireNonNull(host, "host");
        String body = substituteArguments(skill.promptBody(), arguments);
        List<Message> seed = buildForkSeed(skill.meta().forkContext(), host.snapshotParentMessages());
        return host.runSubAgent(body, seed, skill.meta().model());
    }

    static String substituteArguments(String body, String arguments) {
        String source = Objects.requireNonNullElse(body, "");
        if (arguments == null || arguments.isBlank()) {
            return source;
        }
        if (source.contains("$ARGUMENTS")) {
            return source.replace("$ARGUMENTS", arguments);
        }
        return source + "\n\n## User Request\n\n" + arguments;
    }

    static List<Message> buildForkSeed(String forkContext, List<Message> parentMessages) {
        List<Message> parent = parentMessages == null ? List.of() : List.copyOf(parentMessages);
        if ("full".equalsIgnoreCase(forkContext)) {
            return parent;
        }
        if ("recent".equalsIgnoreCase(forkContext)) {
            int start = Math.max(0, parent.size() - FORK_RECENT_COUNT);
            return parent.subList(start, parent.size());
        }
        return List.of();
    }
}
