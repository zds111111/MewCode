package com.mewcode.team.backend;

import com.mewcode.team.BackendType;

/** 集中创建 Team 执行后端。Pane 后端由后续接线注入。 */
public final class BackendFactory {
    private BackendFactory() {
    }

    public static Backend create(BackendType type) {
        if (type == BackendType.IN_PROCESS) {
            return new InProcessBackend();
        }
        if (type == BackendType.TMUX) {
            return new TmuxBackend();
        }
        if (type == BackendType.ITERM2) {
            return new Iterm2Backend();
        }
        throw new IllegalArgumentException("未知 Team 后端：" + type);
    }
}
