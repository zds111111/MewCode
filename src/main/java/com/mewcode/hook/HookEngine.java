package com.mewcode.hook;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;

/** 按配置声明顺序分派 Hook，并维护会话内 only_once 状态。 */
public final class HookEngine {
    private final List<HookRule> rules;
    private final List<String> sources;
    private final HookExecutor executor;
    private final ReentrantLock onceLock = new ReentrantLock();
    private final Set<String> onceFired = new HashSet<>();

    public HookEngine(List<HookRule> rules, List<String> sources, HookExecutor executor) {
        this.rules = List.copyOf(rules == null ? List.of() : rules);
        this.sources = List.copyOf(sources == null ? List.of() : sources);
        this.executor = executor == null ? new HookExecutor() : executor;
    }

    public DispatchResult dispatch(Event event, Payload payload) {
        List<String> prompts = new ArrayList<>();
        for (HookRule rule : rules) {
            if (rule.event() != event || alreadyFired(rule) || !ConditionEvaluator.evaluate(rule.condition(), payload)) {
                continue;
            }
            if (rule.async()) {
                markOnce(rule);
                Thread.ofVirtual().name("mewcode-hook-" + rule.name()).start(() -> {
                    ExecutionResult result = executor.run(rule, payload, false);
                    logFailure(rule, result);
                });
                continue;
            }

            ExecutionResult result = executor.run(rule, payload, event.isBlocking());
            if (result.error() != null) {
                logFailure(rule, result);
                continue;
            }
            markOnce(rule);
            if (result.prompt() != null) {
                prompts.add(result.prompt());
            }
            if (event.isBlocking() && result.blocked()) {
                return new DispatchResult(true, result.reason(), rule.name(), prompts);
            }
        }
        return new DispatchResult(false, "", "", prompts);
    }

    public void resetForNewSession() {
        onceLock.lock();
        try {
            onceFired.clear();
        } finally {
            onceLock.unlock();
        }
    }

    public List<HookRule> rules() {
        return rules;
    }

    public List<String> sources() {
        return sources;
    }

    private boolean alreadyFired(HookRule rule) {
        if (!rule.onlyOnce()) {
            return false;
        }
        onceLock.lock();
        try {
            return onceFired.contains(rule.name());
        } finally {
            onceLock.unlock();
        }
    }

    private void markOnce(HookRule rule) {
        if (!rule.onlyOnce()) {
            return;
        }
        onceLock.lock();
        try {
            onceFired.add(rule.name());
        } finally {
            onceLock.unlock();
        }
    }

    private static void logFailure(HookRule rule, ExecutionResult result) {
        Throwable error = result.error();
        if (error == null) {
            return;
        }
        String reason = error.getMessage();
        System.err.printf(
                "[hook %s] %s failed: %s%n",
                rule.name(),
                rule.event().wireName(),
                reason == null || reason.isBlank() ? error.getClass().getSimpleName() : reason);
    }
}
