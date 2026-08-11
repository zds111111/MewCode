package com.mewcode.agent;

import com.mewcode.llm.Usage;

import java.util.List;

/**
 * Agent 向界面发送的统一事件流。
 */
public sealed interface AgentEvent permits AgentEvent.Text, AgentEvent.ToolStarted,
        AgentEvent.ToolFinished, AgentEvent.UsageReported, AgentEvent.IterationStarted,
        AgentEvent.Notice, AgentEvent.Done, AgentEvent.Failed, AgentEvent.Approval,
        AgentEvent.Decision, CompactEvent {
    record Text(String delta) implements AgentEvent {
    }

    record ToolStarted(String name, String argumentsPreview) implements AgentEvent {
    }

    record ToolFinished(String name, String argumentsPreview, String result, boolean isError)
            implements AgentEvent {
    }

    record UsageReported(Usage usage) implements AgentEvent {
    }

    record IterationStarted(int iteration) implements AgentEvent {
    }

    /** 只描述模型的外部可观察决策，不包含或暴露私有推理文本。 */
    record Decision(DecisionKind kind, List<String> toolNames) implements AgentEvent {
        public Decision {
            kind = kind == null ? DecisionKind.FINAL_RESPONSE : kind;
            toolNames = toolNames == null ? List.of() : List.copyOf(toolNames);
        }
    }

    enum DecisionKind {
        FINAL_RESPONSE,
        TOOL_CALLS
    }

    record Notice(String message) implements AgentEvent {
    }

    record Done(long elapsedMillis, CompletionReason reason) implements AgentEvent {
        public Done(long elapsedMillis) {
            this(elapsedMillis, CompletionReason.NATURAL);
        }
    }

    record Failed(String message) implements AgentEvent {
    }

    record Approval(ApprovalRequest request) implements AgentEvent {
    }
}
