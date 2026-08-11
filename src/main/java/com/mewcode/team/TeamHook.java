package com.mewcode.team;

import com.mewcode.tool.ToolExecutionResult;

/** Team 模块向既有 Agent 工具暴露的最小接入面。 */
@FunctionalInterface
public interface TeamHook {
    ToolExecutionResult spawnTeammate(TeamSpawnRequest request);
}
