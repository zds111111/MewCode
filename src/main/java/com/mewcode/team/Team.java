package com.mewcode.team;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

/** 一个 Team 的成员状态、配置位置与持久化操作。 */
public final class Team {
    private final ReentrantLock lock = new ReentrantLock();
    private final String name;
    private final String sanitizedName;
    private final String leadAgentId;
    private final BackendType backend;
    private final String description;
    private final Instant createdAt;
    private final Path configDir;
    private final Path configPath;
    private final Path mailboxDir;
    private final Path tasksPath;
    private final List<TeammateInfo> members;

    public Team(Snapshot snapshot, Path configDir) {
        this(
                snapshot.name(),
                snapshot.sanitizedName(),
                snapshot.leadAgentId(),
                snapshot.backend(),
                snapshot.description(),
                Instant.ofEpochMilli(snapshot.createdAt()),
                snapshot.members(),
                configDir);
    }

    public Team(
            String name,
            String sanitizedName,
            String leadAgentId,
            BackendType backend,
            String description,
            Instant createdAt,
            List<TeammateInfo> members,
            Path configDir) {
        this.name = name == null ? "" : name;
        this.sanitizedName = sanitizedName == null ? "" : sanitizedName;
        this.leadAgentId = leadAgentId == null ? "lead" : leadAgentId;
        this.backend = backend == null ? BackendType.IN_PROCESS : backend;
        this.description = description == null ? "" : description;
        this.createdAt = createdAt == null ? Instant.now() : createdAt;
        this.configDir = configDir.toAbsolutePath().normalize();
        this.configPath = this.configDir.resolve("config.json");
        this.mailboxDir = this.configDir.resolve("mailbox");
        this.tasksPath = this.configDir.resolve("tasks.json");
        this.members = new ArrayList<>(members == null ? List.of() : members);
    }

    public String name() {
        return name;
    }

    public String sanitizedName() {
        return sanitizedName;
    }

    public String leadAgentId() {
        return leadAgentId;
    }

    public BackendType backend() {
        return backend;
    }

    public String description() {
        return description;
    }

    public Instant createdAt() {
        return createdAt;
    }

    public Path configDir() {
        return configDir;
    }

    public Path configPath() {
        return configPath;
    }

    public Path mailboxDir() {
        return mailboxDir;
    }

    public Path tasksPath() {
        return tasksPath;
    }

    public List<TeammateInfo> members() {
        lock.lock();
        try {
            return List.copyOf(members);
        } finally {
            lock.unlock();
        }
    }

    public boolean addMember(TeammateInfo member) throws IOException {
        lock.lock();
        try {
            Persistence.reloadFromDiskLocked(this);
            if (memberByNameLocked(member.name()).isPresent()) {
                throw new MemberExistsException(member.name());
            }
            members.add(member);
            saveLocked();
            return true;
        } finally {
            lock.unlock();
        }
    }

    public boolean setMemberActive(String memberName, boolean active) throws IOException {
        lock.lock();
        try {
            Persistence.reloadFromDiskLocked(this);
            for (int index = 0; index < members.size(); index++) {
                TeammateInfo member = members.get(index);
                if (member.name().equals(memberName)) {
                    members.set(index, member.withActive(active));
                    saveLocked();
                    return true;
                }
            }
            return false;
        } finally {
            lock.unlock();
        }
    }

    public boolean removeMember(String memberName) throws IOException {
        lock.lock();
        try {
            Persistence.reloadFromDiskLocked(this);
            boolean removed = members.removeIf(member -> member.name().equals(memberName));
            if (removed) {
                saveLocked();
            }
            return removed;
        } finally {
            lock.unlock();
        }
    }

    public Optional<TeammateInfo> memberByName(String memberName) {
        lock.lock();
        try {
            return memberByNameLocked(memberName);
        } finally {
            lock.unlock();
        }
    }

    /** 从磁盘刷新成员列表后查询指定成员，供跨进程任务派发前读取最新空闲状态。 */
    public Optional<TeammateInfo> reloadMemberByName(String memberName) throws IOException {
        lock.lock();
        try {
            Persistence.reloadFromDiskLocked(this);
            return memberByNameLocked(memberName);
        } finally {
            lock.unlock();
        }
    }

    public Optional<TeammateInfo> memberByAgentId(String agentId) {
        lock.lock();
        try {
            return members.stream().filter(member -> member.agentId().equals(agentId)).findFirst();
        } finally {
            lock.unlock();
        }
    }

    Snapshot snapshot() {
        return new Snapshot(
                name,
                sanitizedName,
                leadAgentId,
                backend,
                description,
                createdAt.toEpochMilli(),
                List.copyOf(members));
    }

    void replaceMembersFromDiskLocked(Snapshot snapshot) {
        members.clear();
        members.addAll(snapshot.members());
    }

    private Optional<TeammateInfo> memberByNameLocked(String memberName) {
        return members.stream().filter(member -> member.name().equals(memberName)).findFirst();
    }

    private void saveLocked() throws IOException {
        Persistence.atomicWriteJson(configPath, snapshot());
    }

    /** 仅保存跨进程共享 Team 状态的 JSON 表示。 */
    public record Snapshot(
            @JsonProperty("name") String name,
            @JsonProperty("sanitizedName") String sanitizedName,
            @JsonProperty("leadAgentId") String leadAgentId,
            @JsonProperty("backend") BackendType backend,
            @JsonProperty("description") String description,
            @JsonProperty("createdAt") long createdAt,
            @JsonProperty("members") List<TeammateInfo> members) {

        @JsonCreator
        public Snapshot {
            members = List.copyOf(members == null ? List.of() : members);
        }
    }
}
