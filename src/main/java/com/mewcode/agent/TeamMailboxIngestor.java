package com.mewcode.agent;

import com.mewcode.permission.Mode;
import com.mewcode.team.TeammateContext;
import com.mewcode.team.mailbox.Message;
import com.mewcode.team.mailbox.MessageType;
import com.mewcode.team.mailbox.ReadUnreadResult;

import java.time.Instant;
import java.util.List;

/** 在队员每次模型调用前，将邮箱未读消息作为系统提醒注入。 */
final class TeamMailboxIngestor {
    private TeamMailboxIngestor() {
    }

    static void ingest(Agent agent, SessionRuntime runtime, TeammateContext context) {
        if (context == null) {
            return;
        }
        try {
            ReadUnreadResult unread = context.readUnread();
            if (unread.messages().isEmpty()) {
                return;
            }
            StringBuilder reminder = new StringBuilder("<incoming-messages>\n收到 ")
                    .append(unread.messages().size())
                    .append(" 条新消息:\n");
            for (int index = 0; index < unread.messages().size(); index++) {
                Message message = unread.messages().get(index);
                reminder.append('[').append(index + 1).append("] 来自 ")
                        .append(message.from())
                        .append("(type=").append(message.type().wireValue())
                        .append(",ts=").append(Instant.ofEpochMilli(message.timestamp()))
                        .append("):\n    ").append(message.text()).append('\n');
                applyPlanResponse(agent, reminder, message);
            }
            reminder.append("</incoming-messages>");
            runtime.appendReminders(List.of(reminder.toString()));
            context.markRead(unread.indices());
        } catch (RuntimeException exception) {
            System.err.println("team: 读取队员邮箱失败：" + safeMessage(exception));
        }
    }

    private static void applyPlanResponse(Agent agent, StringBuilder reminder, Message message) {
        if (message.type() != MessageType.PLAN_APPROVAL_RESPONSE || message.approve() == null) {
            return;
        }
        if (message.approve()) {
            agent.setPermissionMode(Mode.DEFAULT);
            reminder.append("Lead 已批准计划，权限模式已切换为 default。\n");
        } else {
            agent.setPermissionMode(Mode.PLAN);
            reminder.append("Lead 驳回了计划，请根据反馈调整后重新提交。\n");
        }
    }

    private static String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? "未知错误" : message;
    }
}
