package com.mewcode.compact;

import java.time.Instant;

/** 一次成功读取文件的纯文本快照。 */
public record FileReadRecord(String path, String content, Instant timestamp) {
}
