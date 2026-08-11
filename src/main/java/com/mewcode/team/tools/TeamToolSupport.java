package com.mewcode.team.tools;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.mewcode.team.Team;
import com.mewcode.team.TeamManager;
import com.mewcode.team.TeammateInfo;
import com.mewcode.team.tasks.Task;
import com.mewcode.team.tasks.TaskView;
import com.mewcode.tool.ToolContext;

import java.util.ArrayList;
import java.util.List;

/** Team 协作工具共用的上下文解析与 JSON 渲染辅助方法。 */
final class TeamToolSupport {
    static final ObjectMapper JSON = new ObjectMapper();

    private TeamToolSupport() {
    }

    static Team requireTeammateTeam(TeamManager manager) {
        String teamName = ToolContext.current().teammate()
                .map(context -> context.teamName())
                .orElseThrow(() -> new IllegalStateException("协作工具只能由 Team 队员使用"));
        return manager.get(teamName)
                .orElseThrow(() -> new IllegalStateException("当前 Team 不存在：" + teamName));
    }

    static Team requireLeadOrTeammateTeam(TeamManager manager) {
        if (ToolContext.current().teammate().isPresent()) {
            return requireTeammateTeam(manager);
        }
        return manager.list().stream()
                .max(java.util.Comparator.comparing(Team::createdAt))
                .orElseThrow(() -> new IllegalStateException("尚未创建 Team，无法发送 Team 消息"));
    }

    static String senderName() {
        return ToolContext.current().teammate()
                .map(context -> context.memberName())
                .orElse("lead");
    }

    static String text(JsonNode arguments, String field) {
        JsonNode value = arguments == null ? null : arguments.get(field);
        return value != null && value.isTextual() ? value.asText().strip() : "";
    }

    static List<String> strings(JsonNode arguments, String field) {
        JsonNode value = arguments == null ? null : arguments.get(field);
        if (value == null || value.isNull()) {
            return List.of();
        }
        if (!value.isArray()) {
            throw new IllegalArgumentException(field + " 必须是字符串数组");
        }
        List<String> result = new ArrayList<>();
        for (JsonNode item : value) {
            if (!item.isTextual() || item.asText().isBlank()) {
                throw new IllegalArgumentException(field + " 只能包含非空字符串");
            }
            result.add(item.asText().strip());
        }
        return List.copyOf(result);
    }

    static ObjectNode taskJson(Task task) {
        ObjectNode result = JSON.createObjectNode();
        result.put("id", task.id());
        result.put("title", task.title());
        result.put("description", task.description());
        result.put("status", task.status().wireValue());
        result.put("assignee", task.assignee());
        result.put("createdAt", task.createdAt());
        result.put("updatedAt", task.updatedAt());
        array(result, "blockedBy", task.blockedBy());
        array(result, "blocks", task.blocks());
        return result;
    }

    static ArrayNode taskViewsJson(List<TaskView> views) {
        ArrayNode result = JSON.createArrayNode();
        for (TaskView view : views) {
            ObjectNode item = taskJson(view.task());
            item.put("isReady", view.isReady());
            result.add(item);
        }
        return result;
    }

    static TeammateInfo resolveRecipient(TeamManager manager, Team team, String value) {
        if ("lead".equals(value)) {
            return team.memberByName("lead")
                    .orElseThrow(() -> new IllegalStateException("Team 缺少 Lead 成员"));
        }
        TeammateInfo byName = team.memberByName(value).orElse(null);
        if (byName != null) {
            return byName;
        }
        String agentId = manager.registry().resolve(value).orElse(null);
        if (agentId == null) {
            throw new IllegalArgumentException("未找到 Team 成员：" + value);
        }
        return team.memberByAgentId(agentId)
                .orElseThrow(() -> new IllegalArgumentException("目标成员不属于当前 Team：" + value));
    }

    private static void array(ObjectNode object, String field, List<String> values) {
        ArrayNode array = object.putArray(field);
        values.forEach(array::add);
    }
}
