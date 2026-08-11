package com.mewcode.compact;

/** 上下文管理使用的固定阈值。 */
public final class CompactConstants {
    /** 单条工具结果落盘阈值，单位为 UTF-8 字节。 */
    public static final int SINGLE_RESULT_LIMIT = 50_000;
    /** 同一条工具结果消息的聚合阈值，单位为 UTF-8 字节。 */
    public static final int MESSAGE_AGGREGATE_LIMIT = 200_000;
    /** 为摘要输出预留的 token。 */
    public static final int SUMMARY_RESERVE = 20_000;
    /** 自动摘要额外保留的安全余量。 */
    public static final int AUTO_SAFETY_MARGIN = 13_000;
    /** 手动与紧急摘要使用的安全余量。 */
    public static final int MANUAL_SAFETY_MARGIN = 3_000;
    /** 恢复段最多保留的已读文件数量。 */
    public static final int RECOVERY_FILE_LIMIT = 5;
    /** 单个恢复文件快照的 token 上限。 */
    public static final int RECOVERY_TOKENS_PER_FILE = 5_000;
    /** 摘要后保留近期原文的 token 下限。 */
    public static final int RECENT_KEEP_TOKENS = 10_000;
    /** 摘要后保留近期原文的消息数量下限。 */
    public static final int RECENT_KEEP_MESSAGES = 5;
    /** 自动摘要连续失败的熔断阈值。 */
    public static final int MAX_CONSECUTIVE_AUTO_COMPACT_FAILURES = 3;
    /** 摘要请求本身过长时的直接重试次数。 */
    public static final int PTL_RETRY_LIMIT = 3;
    /** 直接重试耗尽后每次丢弃的历史组比例。 */
    public static final double PTL_DROP_PERCENTAGE = 0.2;
    /** 字符到 token 的估算比例。 */
    public static final double ESTIMATE_CHARS_PER_TOKEN = 3.5;
    /** 预览头部的 UTF-8 字节上限。 */
    public static final int PREVIEW_HEAD_BYTES = 2_048;
    /** 预览头部的行数上限。 */
    public static final int PREVIEW_HEAD_LINES = 20;

    private CompactConstants() {
    }
}
