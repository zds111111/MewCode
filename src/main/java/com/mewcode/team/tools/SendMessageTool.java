package com.mewcode.team.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mewcode.task.BackgroundTask;
import com.mewcode.task.Status;
import com.mewcode.team.BackendType;
import com.mewcode.team.Team;
import com.mewcode.team.TeamManager;
import com.mewcode.team.TeammateInfo;
import com.mewcode.team.backend.Backend;
import com.mewcode.team.backend.BackendFactory;
import com.mewcode.team.mailbox.Mailbox;
import com.mewcode.team.mailbox.Message;
import com.mewcode.team.mailbox.MessageType;
import com.mewcode.tool.Tool;
import com.mewcode.tool.ToolExecutionResult;

import java.util.List;
import java.util.Map;

/** 在当前 Team 内投递文本或结构化消息，并唤醒目标队员。 */
public final class SendMessageTool implements Tool {
    private final TeamManager manager;

    public SendMessageTool(TeamManager manager) {
        this.manager = manager;
    }

    @Override
    public String name() {
        return "SendMessage";
    }

    @Override
    public String description() {
        return "向当前 Team 的成员发送消息，可按姓名、agentId 或 * 广播。";
    }

    @Override
    public Map<String, Object> schema() {
        return Map.of(
                "type", "object",
                "properties", Map.of(
                        "to", Map.of("type", "string"),
                        "content", Map.of("type", "string"),
                        "name", Map.of("type", "string"),
                        "message", Map.of("type", "string"),
                        "type", Map.of(
                                "type", "string",
                                "enum", List.of(
                                        "text",
                                        "shutdown_request",
                                        "shutdown_response",
                                        "plan_approval_response")),
                        "request_id", Map.of("type", "string"),
                        "approve", Map.of("type", "boolean")),
                "additionalProperties", false);
    }

    @Override
    public boolean readOnly() {
        return false;
    }

    @Override
    public ToolExecutionResult execute(JsonNode arguments) {
        if (com.mewcode.tool.ToolContext.current().teammate().isEmpty()
                && !arguments.hasNonNull("to")) {
            return executeBackground(arguments);
        }
        String to = TeamToolSupport.text(arguments, "to");
        String content = TeamToolSupport.text(arguments, "content");
        if (to.isBlank() || content.isBlank()) {
            return ToolExecutionResult.error("to 和 content 不能为空");
        }
        try {
            Team team = TeamToolSupport.requireLeadOrTeammateTeam(manager);
            String sender = TeamToolSupport.senderName();
            MessageType type = parseType(TeamToolSupport.text(arguments, "type"));
            String requestId = TeamToolSupport.text(arguments, "request_id");
            Boolean approve = arguments.has("approve") && !arguments.get("approve").isNull()
                    ? arguments.get("approve").asBoolean()
                    : null;
            validate(type, sender, to, requestId, approve);

            List<TeammateInfo> recipients = recipients(team, to, sender);
            Mailbox mailbox = new Mailbox(team.mailboxDir());
            long timestamp = System.currentTimeMillis();
            for (TeammateInfo recipient : recipients) {
                manager.syncMemberWorktreeBeforeTask(team, recipient);
                mailbox.write(recipient.agentId(), new Message(
                        sender, content, timestamp, false, "", type, requestId, approve));
                wakeOrResume(team, recipient, content, type);
            }

            ObjectNode result = TeamToolSupport.JSON.createObjectNode();
            ArrayNode delivered = result.putArray("deliveredTo");
            recipients.forEach(member -> delivered.add(member.agentId()));
            result.put("timestamp", timestamp);
            return ToolExecutionResult.ok(result.toString());
        } catch (Exception exception) {
            return ToolExecutionResult.error("发送 Team 消息失败：" + message(exception));
        }
    }

    private ToolExecutionResult executeBackground(JsonNode arguments) {
        String name = TeamToolSupport.text(arguments, "name");
        String message = TeamToolSupport.text(arguments, "message");
        if (name.isBlank() || message.isBlank()) {
            return ToolExecutionResult.error("name 和 message 不能为空");
        }
        try {
            String taskId = manager.taskManager().sendMessage(name, message);
            return ToolExecutionResult.ok("{\"task_id\":\"" + taskId + "\",\"status\":\"resumed\"}");
        } catch (IllegalArgumentException | IllegalStateException exception) {
            return ToolExecutionResult.error(exception.getMessage());
        }
    }

    private void wakeOrResume(Team team, TeammateInfo recipient, String content, MessageType type) throws Exception {
        if (recipient.backendType() == BackendType.IN_PROCESS) {
            if (type != MessageType.TEXT || recipient.name().equals("lead")) {
                return;
            }
            BackgroundTask task = manager.taskManager().get(recipient.agentId()).orElse(null);
            if (task != null && task.status() != Status.RUNNING) {
                team.setMemberActive(recipient.name(), true);
                manager.taskManager().sendMessage(recipient.name(), content);
            }
            return;
        }
        Backend backend = BackendFactory.create(recipient.backendType());
        backend.wake(recipient.paneId(), recipient.agentId());
    }

    private List<TeammateInfo> recipients(Team team, String to, String sender) {
        if (!"*".equals(to)) {
            return List.of(TeamToolSupport.resolveRecipient(manager, team, to));
        }
        return team.members().stream()
                .filter(member -> !member.name().equals(sender))
                .toList();
    }

    private static MessageType parseType(String value) {
        return value.isBlank() ? MessageType.TEXT : MessageType.fromWire(value);
    }

    private static void validate(
            MessageType type,
            String sender,
            String target,
            String requestId,
            Boolean approve) {
        if (type == MessageType.PLAN_APPROVAL_RESPONSE && !"lead".equals(sender)) {
            throw new IllegalArgumentException("plan_approval_response 只能由 Lead 发送");
        }
        if (type == MessageType.PLAN_APPROVAL_RESPONSE && (requestId.isBlank() || approve == null)) {
            throw new IllegalArgumentException("plan_approval_response 必须提供 request_id 和 approve");
        }
        if (type == MessageType.SHUTDOWN_RESPONSE) {
            if (!"lead".equals(target)) {
                throw new IllegalArgumentException("shutdown_response 只能发送给 Lead");
            }
            if (approve == null) {
                throw new IllegalArgumentException("shutdown_response 必须提供 approve");
            }
        }
    }

    private static String message(Exception exception) {
        return exception.getMessage() == null ? "未知错误" : exception.getMessage();
    }
}
