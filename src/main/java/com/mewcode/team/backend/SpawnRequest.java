package com.mewcode.team.backend;

/** 创建队员运行实例所需的跨后端参数。 */
public record SpawnRequest(
        String teamName,
        String memberName,
        String agentId,
        String worktreePath,
        String sessionDir,
        String agentType,
        String model,
        String initialPrompt,
        boolean planModeRequired,
        Object subAgent,
        Object conversation,
        Object taskManager) {
}
