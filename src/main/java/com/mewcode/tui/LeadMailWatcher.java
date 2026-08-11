package com.mewcode.tui;

import com.mewcode.agent.SessionRuntime;
import com.mewcode.team.TeamManager;
import com.mewcode.tui.tea.LeadMailMessage;
import com.mewcode.tui.tea.Program;

import java.time.Duration;
import java.util.List;

/** 后台轮询 Team Lead 邮箱，并唤醒 TUI 处理队员更新。 */
final class LeadMailWatcher {
    private LeadMailWatcher() {
    }

    static void start(Program program, TeamManager manager, SessionRuntime runtime) {
        Thread.ofVirtual().name("mewcode-lead-mail-watcher").start(() -> {
            while (!Thread.currentThread().isInterrupted()) {
                List<TeamManager.LeadMessage> messages = manager.pollLeadMailboxes();
                if (!messages.isEmpty()) {
                    runtime.appendReminders(List.of(buildReminder(messages)));
                    program.send(new LeadMailMessage(messages.size()));
                }
                try {
                    Thread.sleep(Duration.ofSeconds(1));
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    return;
                }
            }
        });
    }

    private static String buildReminder(List<TeamManager.LeadMessage> messages) {
        StringBuilder reminder = new StringBuilder("<team-update>\n");
        for (TeamManager.LeadMessage message : messages) {
            reminder.append('[').append(message.teamName()).append("] ")
                    .append(message.from())
                    .append(" (type=").append(message.type().wireValue()).append("):\n")
                    .append(message.text())
                    .append('\n');
        }
        return reminder.append("</team-update>").toString();
    }
}
