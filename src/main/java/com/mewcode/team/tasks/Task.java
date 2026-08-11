package com.mewcode.team.tasks;

import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/** Team 共享任务清单中的持久化条目。 */
public record Task(
        @JsonProperty("id") String id,
        @JsonProperty("title") String title,
        @JsonProperty("description") String description,
        @JsonProperty("status") Status status,
        @JsonProperty("assignee") String assignee,
        @JsonProperty("blockedBy") List<String> blockedBy,
        @JsonProperty("blocks") List<String> blocks,
        @JsonProperty("createdAt") long createdAt,
        @JsonProperty("updatedAt") long updatedAt) {

    public Task {
        id = id == null ? "" : id;
        title = title == null ? "" : title;
        description = description == null ? "" : description;
        status = status == null ? Status.PENDING : status;
        assignee = assignee == null ? "" : assignee;
        blockedBy = List.copyOf(blockedBy == null ? List.of() : blockedBy);
        blocks = List.copyOf(blocks == null ? List.of() : blocks);
    }
}
