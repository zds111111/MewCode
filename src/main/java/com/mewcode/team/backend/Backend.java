package com.mewcode.team.backend;

import com.mewcode.team.BackendType;

import java.io.IOException;

/** 屏蔽不同 Team 队员执行后端差异的最小接口。 */
public interface Backend {
    BackendType type();

    SpawnResult spawn(SpawnRequest request) throws IOException;

    void wake(String paneId, String agentId) throws IOException;

    void kill(String paneId, String agentId) throws IOException;
}
