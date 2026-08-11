package com.mewcode.task;

import com.mewcode.agent.Agent;
import com.mewcode.conversation.ConversationManager;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/** 一个后台子 Agent 的可查询状态快照。 */
public final class BackgroundTask {
    private final String id;
    private final String name;
    final Agent agent;
    final ConversationManager conversation;
    private final String initialTask;
    private final Instant startTime;
    final AtomicBoolean cancelFlag;
    final AtomicInteger toolCount = new AtomicInteger();
    volatile Status status = Status.RUNNING;
    volatile String result = "";
    volatile Throwable error;
    volatile Instant endTime;
    volatile Usage usage = new Usage(0, 0);
    volatile String lastActivity = "";

    BackgroundTask(String id, String name, Agent agent, ConversationManager conversation, String initialTask,
                   AtomicBoolean cancelFlag) {
        this.id = id;
        this.name = name == null ? "" : name;
        this.agent = agent;
        this.conversation = conversation;
        this.initialTask = initialTask == null ? "" : initialTask;
        this.cancelFlag = cancelFlag;
        this.startTime = Instant.now();
    }

    public String id() { return id; }
    public String name() { return name; }
    public String initialTask() { return initialTask; }
    public Status status() { return status; }
    public String result() { return result; }
    public Throwable error() { return error; }
    public Instant startTime() { return startTime; }
    public Instant endTime() { return endTime; }
    public Usage usage() { return usage; }
    public int toolCount() { return toolCount.get(); }
    public String lastActivity() { return lastActivity; }
}
