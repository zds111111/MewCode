package com.mewcode.agent;

import com.mewcode.permission.Outcome;

import java.util.concurrent.BlockingQueue;

/** 等待终端用户批准的一次工具调用。 */
public record ApprovalRequest(
        String name,
        String arguments,
        String reason,
        BlockingQueue<Outcome> respond) {
}
