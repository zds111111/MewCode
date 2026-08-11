package com.mewcode.team.mailbox;

import java.util.List;

/** 邮箱中未读消息及其原始数组下标。 */
public record ReadUnreadResult(List<Integer> indices, List<Message> messages) {
    public ReadUnreadResult {
        indices = List.copyOf(indices);
        messages = List.copyOf(messages);
    }
}
