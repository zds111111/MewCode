package com.mewcode.team.backend;

/** 后端启动队员后返回的 pane 与实际 Agent 标识。 */
public record SpawnResult(String paneId, String agentId) {
    public SpawnResult {
        paneId = paneId == null ? "" : paneId;
        agentId = agentId == null ? "" : agentId;
    }
}
