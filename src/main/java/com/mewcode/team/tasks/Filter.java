package com.mewcode.team.tasks;

import java.util.Optional;

/** Team 任务列表的可选状态过滤条件。 */
public record Filter(Optional<Status> status) {
    public Filter {
        status = status == null ? Optional.empty() : status;
    }
}
