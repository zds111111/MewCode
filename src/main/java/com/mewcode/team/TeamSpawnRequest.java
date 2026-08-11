package com.mewcode.team;

import com.mewcode.agent.Agent;
import com.mewcode.conversation.ConversationManager;

/** Agent 工具进入 Team 分支时传给 TeamManager 的请求。 */
public record TeamSpawnRequest(
        Agent owner,
        String teamName,
        String prompt,
        String description,
        String subagentType,
        String model,
        String memberName,
        boolean runInBackground,
        ConversationManager parentConversation) {
}
