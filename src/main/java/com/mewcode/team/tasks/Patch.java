package com.mewcode.team.tasks;

import java.util.List;
import java.util.Optional;

/** 对 Team 任务的部分更新请求。 */
public record Patch(
        Optional<String> title,
        Optional<String> description,
        Optional<Status> status,
        Optional<String> assignee,
        List<String> addBlocks,
        List<String> addBlockedBy,
        List<String> removeBlocks,
        List<String> removeBlockedBy) {

    public Patch {
        title = title == null ? Optional.empty() : title;
        description = description == null ? Optional.empty() : description;
        status = status == null ? Optional.empty() : status;
        assignee = assignee == null ? Optional.empty() : assignee;
        addBlocks = List.copyOf(addBlocks == null ? List.of() : addBlocks);
        addBlockedBy = List.copyOf(addBlockedBy == null ? List.of() : addBlockedBy);
        removeBlocks = List.copyOf(removeBlocks == null ? List.of() : removeBlocks);
        removeBlockedBy = List.copyOf(removeBlockedBy == null ? List.of() : removeBlockedBy);
    }

    public static Patch empty() {
        return new Patch(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty(), List.of(), List.of(), List.of(), List.of());
    }
}
