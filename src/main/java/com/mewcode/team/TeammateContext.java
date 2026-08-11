package com.mewcode.team;

import com.mewcode.team.mailbox.ReadUnreadResult;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

/** 注入到队员工具调用中的 Team 身份与后端上下文。 */
public record TeammateContext(
        String teamName,
        String memberName,
        String agentId,
        BackendType backendType,
        Supplier<ReadUnreadResult> unreadReader,
        Consumer<List<Integer>> readMarker) {
    public TeammateContext {
        teamName = teamName == null ? "" : teamName;
        memberName = memberName == null ? "" : memberName;
        agentId = agentId == null ? "" : agentId;
        backendType = backendType == null ? BackendType.IN_PROCESS : backendType;
        unreadReader = unreadReader == null
                ? () -> new ReadUnreadResult(List.of(), List.of())
                : unreadReader;
        readMarker = readMarker == null ? indices -> {
        } : readMarker;
    }

    public TeammateContext(String teamName, String memberName, String agentId, BackendType backendType) {
        this(teamName, memberName, agentId, backendType, null, null);
    }

    public ReadUnreadResult readUnread() {
        return unreadReader.get();
    }

    public void markRead(List<Integer> indices) {
        readMarker.accept(indices == null ? List.of() : List.copyOf(indices));
    }
}
