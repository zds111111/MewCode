package com.mewcode.team.registry;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.locks.ReentrantLock;

/** Team 与既有后台任务共用的 Agent 名称双向索引。 */
public final class AgentNameRegistry {
    private final ReentrantLock lock = new ReentrantLock();
    private final Map<String, String> byName = new LinkedHashMap<>();
    private final Map<String, String> byId = new LinkedHashMap<>();

    public void register(String name, String agentId) {
        if (name == null || name.isBlank() || agentId == null || agentId.isBlank()) {
            throw new IllegalArgumentException("队员名称和 agentId 不能为空");
        }
        lock.lock();
        try {
            String previousId = byName.remove(name);
            if (previousId != null) {
                byId.remove(previousId);
            }
            String previousName = byId.remove(agentId);
            if (previousName != null) {
                byName.remove(previousName);
            }
            byName.put(name, agentId);
            byId.put(agentId, name);
        } finally {
            lock.unlock();
        }
    }

    public void unregister(String name) {
        lock.lock();
        try {
            String agentId = byName.remove(name);
            if (agentId != null) {
                byId.remove(agentId);
            }
        } finally {
            lock.unlock();
        }
    }

    public void unregisterByAgentId(String agentId) {
        lock.lock();
        try {
            String name = byId.remove(agentId);
            if (name != null) {
                byName.remove(name);
            }
        } finally {
            lock.unlock();
        }
    }

    public Optional<String> resolve(String nameOrId) {
        lock.lock();
        try {
            String resolved = byName.get(nameOrId);
            return resolved != null
                    ? Optional.of(resolved)
                    : byId.containsKey(nameOrId) ? Optional.of(nameOrId) : Optional.empty();
        } finally {
            lock.unlock();
        }
    }

    public Optional<String> nameOf(String agentId) {
        lock.lock();
        try {
            return Optional.ofNullable(byId.get(agentId));
        } finally {
            lock.unlock();
        }
    }

    public Map<String, String> snapshot() {
        lock.lock();
        try {
            return Map.copyOf(byName);
        } finally {
            lock.unlock();
        }
    }
}
