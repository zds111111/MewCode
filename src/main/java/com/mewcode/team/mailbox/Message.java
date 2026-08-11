package com.mewcode.team.mailbox;

import com.fasterxml.jackson.annotation.JsonProperty;

/** 一条存储在队员邮箱中的消息。 */
public record Message(
        @JsonProperty("from") String from,
        @JsonProperty("text") String text,
        @JsonProperty("timestamp") long timestamp,
        @JsonProperty("read") boolean read,
        @JsonProperty("color") String color,
        @JsonProperty("type") MessageType type,
        @JsonProperty("requestId") String requestId,
        @JsonProperty("approve") Boolean approve) {

    public Message {
        from = from == null ? "" : from;
        text = text == null ? "" : text;
        color = color == null ? "" : color;
        type = type == null ? MessageType.TEXT : type;
        requestId = requestId == null ? "" : requestId;
    }

    public Message withRead(boolean nextRead) {
        return new Message(from, text, timestamp, nextRead, color, type, requestId, approve);
    }

    public Message withTimestamp(long nextTimestamp) {
        return new Message(from, text, nextTimestamp, read, color, type, requestId, approve);
    }
}
