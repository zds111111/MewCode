package com.mewcode.compact;

import com.mewcode.agent.SessionRuntime;
import com.mewcode.compact.state.ContentReplacementState;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.conversation.Message;
import com.mewcode.llm.CancellationToken;
import com.mewcode.llm.LlmClient;
import com.mewcode.llm.StreamEvent;
import com.mewcode.llm.ToolDefinition;
import com.mewcode.llm.ToolResult;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

/** 编排工具结果落盘、自动摘要、手动摘要和紧急摘要。 */
public final class ContextCompactor {
    public enum TriggerKind {
        AUTO,
        MANUAL,
        EMERGENCY
    }

    public record Result(long beforeTokens, long afterTokens, boolean summarized, Throwable error) {
        public boolean succeeded() {
            return error == null;
        }
    }

    private ContextCompactor() {
    }

    public static Result manage(
            ConversationManager conversation,
            LlmClient client,
            List<ToolDefinition> tools,
            SessionRuntime runtime,
            TriggerKind trigger,
            CancellationToken cancellation) {
        long before = Token.estimateTokens(
                runtime.usageAnchor(), conversation.getMessages(), runtime.anchorMessageCount());
        List<Message> messages = conversation.getMessages();

        if (trigger != TriggerKind.MANUAL) {
            List<Message> snipped = offloadAndSnip(messages, runtime);
            if (!snipped.equals(messages)) {
                conversation.replaceMessages(snipped);
                messages = snipped;
            }
        }

        long afterLayerOne = Token.estimateTokens(
                runtime.usageAnchor(), messages, runtime.anchorMessageCount());
        if (trigger == TriggerKind.AUTO) {
            int threshold = runtime.contextWindow()
                    - CompactConstants.SUMMARY_RESERVE
                    - CompactConstants.AUTO_SAFETY_MARGIN;
            if (threshold <= 0 || afterLayerOne < threshold || runtime.autoTracking().tripped()) {
                return new Result(before, afterLayerOne, false, null);
            }
        }

        try {
            List<Message> compacted = compact(messages, client, tools, runtime, cancellation);
            conversation.replaceMessages(compacted);
            long after = Token.estimateMessages(compacted);
            if (trigger == TriggerKind.AUTO) {
                runtime.autoTracking().recordSuccess();
            }
            return new Result(before, after, true, null);
        } catch (CompactException exception) {
            if (trigger == TriggerKind.AUTO) {
                runtime.autoTracking().recordFailure();
            }
            return new Result(before, afterLayerOne, false, exception);
        }
    }

    public static List<Message> offloadAndSnip(List<Message> messages, SessionRuntime runtime) {
        List<Message> rewritten = new ArrayList<>(messages.size());
        for (Message message : messages) {
            if (message.role() != Message.Role.TOOL || message.toolResults().isEmpty()) {
                rewritten.add(message);
                continue;
            }
            rewritten.add(rewriteToolMessage(message, runtime));
        }
        return List.copyOf(rewritten);
    }

    private static Message rewriteToolMessage(Message message, SessionRuntime runtime) {
        List<ToolResult> results = message.toolResults();
        List<Integer> order = new ArrayList<>();
        long remainingBytes = 0;
        for (int index = 0; index < results.size(); index++) {
            order.add(index);
            remainingBytes += Token.utf8Bytes(results.get(index).content());
        }
        order.sort(Comparator.comparingInt((Integer index) ->
                Token.utf8Bytes(results.get(index).content())).reversed());

        Map<Integer, String> contents = new HashMap<>();
        for (int index : order) {
            ToolResult result = results.get(index);
            String original = result.content();
            int originalBytes = Token.utf8Bytes(original);
            boolean shouldReplace = originalBytes > CompactConstants.SINGLE_RESULT_LIMIT
                    || remainingBytes > CompactConstants.MESSAGE_AGGREGATE_LIMIT;
            String chosen = runtime.replacements().decideOnce(
                    result.toolCallId(),
                    original,
                    () -> decideReplacement(runtime, result.toolCallId(), original, shouldReplace));
            contents.put(index, chosen);
            remainingBytes = remainingBytes - originalBytes + Token.utf8Bytes(chosen);
        }

        List<ToolResult> rewritten = new ArrayList<>(results.size());
        for (int index = 0; index < results.size(); index++) {
            ToolResult original = results.get(index);
            rewritten.add(new ToolResult(
                    original.toolCallId(), contents.getOrDefault(index, original.content()), original.isError()));
        }
        return new Message(message.role(), message.content(), message.toolCalls(), rewritten);
    }

    private static ContentReplacementState.DecisionResult decideReplacement(
            SessionRuntime runtime,
            String toolUseId,
            String content,
            boolean shouldReplace) {
        if (!shouldReplace) {
            return new ContentReplacementState.DecisionResult(ContentReplacementState.Decision.KEPT, null);
        }
        try {
            Path spillPath = spill(runtime, toolUseId, content);
            String preview = buildPreview(
                    Token.utf8Bytes(content), headPreview(content), spillPath);
            return new ContentReplacementState.DecisionResult(
                    ContentReplacementState.Decision.REPLACED, preview);
        } catch (IOException exception) {
            return new ContentReplacementState.DecisionResult(ContentReplacementState.Decision.SKIP, null);
        }
    }

    private static Path spill(SessionRuntime runtime, String toolUseId, String content) throws IOException {
        Path target = runtime.session().spillDirectory().resolve(toolUseId);
        if (Files.exists(target)) {
            return target;
        }
        Files.writeString(
                target,
                content,
                StandardCharsets.UTF_8,
                StandardOpenOption.CREATE_NEW,
                StandardOpenOption.WRITE);
        return target;
    }

    static String buildPreview(int originalBytes, String head, Path spillPath) {
        return """
                [content offloaded] original size: %d bytes
                [saved to] %s
                [head preview]
                %s
                完整内容已保存到上述路径；如需查看，请使用文件读取工具读取该路径，不要凭头部预览猜测全文。
                """.formatted(originalBytes, spillPath, head);
    }

    static String headPreview(String content) {
        String[] lines = content.split("\\R", CompactConstants.PREVIEW_HEAD_LINES + 1);
        String head = String.join("\n", java.util.Arrays.copyOf(
                lines, Math.min(lines.length, CompactConstants.PREVIEW_HEAD_LINES)));
        return truncateUtf8(head, CompactConstants.PREVIEW_HEAD_BYTES);
    }

    private static String truncateUtf8(String text, int maxBytes) {
        if (Token.utf8Bytes(text) <= maxBytes) {
            return text;
        }
        StringBuilder result = new StringBuilder();
        int bytes = 0;
        for (int offset = 0; offset < text.length(); ) {
            int codePoint = text.codePointAt(offset);
            String codePointText = new String(Character.toChars(codePoint));
            int codePointBytes = Token.utf8Bytes(codePointText);
            if (bytes + codePointBytes > maxBytes) {
                break;
            }
            result.append(codePointText);
            bytes += codePointBytes;
            offset += Character.charCount(codePoint);
        }
        return result.toString();
    }

    private static List<Message> compact(
            List<Message> messages,
            LlmClient client,
            List<ToolDefinition> tools,
            SessionRuntime runtime,
            CancellationToken cancellation) throws CompactException {
        if (messages.isEmpty()) {
            throw new CompactException("没有可压缩的会话历史");
        }
        String summary = summarizeWithRetry(messages, client, cancellation);
        String recovery = Recovery.buildAttachment(runtime.recovery().snapshot(), tools);
        List<Message> tail = pickRecentTail(messages);
        List<Message> compacted = new ArrayList<>();
        compacted.add(Message.user(summary + "\n\n" + recovery));
        if (!tail.isEmpty() && tail.getFirst().role() == Message.Role.USER) {
            compacted.add(Message.assistant("已恢复上下文，请继续。"));
        }
        compacted.addAll(tail);
        return List.copyOf(compacted);
    }

    private static String summarizeWithRetry(
            List<Message> messages,
            LlmClient client,
            CancellationToken cancellation) throws CompactException {
        List<List<Message>> groups = groupByUserTurn(messages);
        int attempts = 0;
        while (!groups.isEmpty()) {
            List<Message> attemptMessages = flatten(groups);
            try {
                return SummaryPrompt.extractSummary(summarizeOnce(attemptMessages, client, cancellation));
            } catch (SummaryFailure failure) {
                if (!PromptTooLongException.matches(failure)) {
                    throw new CompactException("摘要请求失败：" + failure.getMessage(), failure.getCause());
                }
                int drop = attempts < CompactConstants.PTL_RETRY_LIMIT
                        ? 1
                        : Math.max(1, (int) Math.ceil(groups.size() * CompactConstants.PTL_DROP_PERCENTAGE));
                if (drop >= groups.size()) {
                    break;
                }
                groups = new ArrayList<>(groups.subList(drop, groups.size()));
                attempts++;
            }
        }
        throw new CompactException("摘要请求仍然超过上下文窗口");
    }

    private static String summarizeOnce(
            List<Message> messages,
            LlmClient client,
            CancellationToken cancellation) throws SummaryFailure {
        ConversationManager request = new ConversationManager();
        request.replaceMessages(List.of(Message.user(SummaryPrompt.build(messages))));
        BlockingQueue<StreamEvent> stream = client.stream(request, List.of(), List.of(), cancellation);
        StringBuilder text = new StringBuilder();
        try {
            while (true) {
                if (cancellation.isCancelled()) {
                    throw new SummaryFailure("摘要已取消", null);
                }
                StreamEvent event = stream.poll(100, TimeUnit.MILLISECONDS);
                if (event == null) {
                    continue;
                }
                if (event instanceof StreamEvent.TextDelta delta) {
                    text.append(delta.text());
                } else if (event instanceof StreamEvent.StreamEnd) {
                    return text.toString();
                } else if (event instanceof StreamEvent.Error error) {
                    throw new SummaryFailure(error.message(), error.cause());
                }
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new SummaryFailure("摘要线程被中断", exception);
        }
    }

    private static List<List<Message>> groupByUserTurn(List<Message> messages) {
        List<List<Message>> groups = new ArrayList<>();
        List<Message> current = new ArrayList<>();
        for (Message message : messages) {
            if (message.role() == Message.Role.USER && !current.isEmpty()) {
                groups.add(List.copyOf(current));
                current = new ArrayList<>();
            }
            current.add(message);
        }
        if (!current.isEmpty()) {
            groups.add(List.copyOf(current));
        }
        return groups;
    }

    private static List<Message> flatten(List<List<Message>> groups) {
        List<Message> messages = new ArrayList<>();
        groups.forEach(messages::addAll);
        return messages;
    }

    static List<Message> pickRecentTail(List<Message> messages) {
        int start = messages.size();
        long tokens = 0;
        while (start > 0
                && (messages.size() - start < CompactConstants.RECENT_KEEP_MESSAGES
                || tokens < CompactConstants.RECENT_KEEP_TOKENS)) {
            start--;
            tokens = Token.estimateMessages(messages.subList(start, messages.size()));
        }
        while (start > 0 && messages.get(start).role() == Message.Role.TOOL) {
            start--;
        }
        return List.copyOf(messages.subList(start, messages.size()));
    }

    private static final class SummaryFailure extends Exception {
        private SummaryFailure(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
