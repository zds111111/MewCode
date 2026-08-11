package com.mewcode.team.backend;

import com.mewcode.agent.Agent;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.task.Manager;
import com.mewcode.team.BackendType;

import java.io.IOException;

/** 在主进程中使用现有后台任务管理器运行 Team 队员。 */
public final class InProcessBackend implements Backend {
    @Override
    public BackendType type() {
        return BackendType.IN_PROCESS;
    }

    @Override
    public SpawnResult spawn(SpawnRequest request) throws IOException {
        if (!(request.subAgent() instanceof Agent agent)
                || !(request.conversation() instanceof ConversationManager conversation)
                || !(request.taskManager() instanceof Manager manager)) {
            throw new IOException("同进程 Team 后端缺少 Agent、Conversation 或 TaskManager");
        }
        String taskId = manager.launch(
                agent,
                conversation,
                request.memberName(),
                request.initialPrompt(),
                request.initialPrompt());
        return new SpawnResult("", taskId);
    }

    @Override
    public void wake(String paneId, String agentId) {
        // 同进程队员会在下一轮运行时自然读取邮箱。
    }

    @Override
    public void kill(String paneId, String agentId) {
        // TeamManager 在实际接线时持有相同的 Manager，用它终止后台任务。
    }
}
