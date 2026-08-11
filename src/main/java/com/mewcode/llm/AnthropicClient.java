package com.mewcode.llm;

import com.anthropic.client.okhttp.AnthropicOkHttpClient;
import com.anthropic.core.JsonValue;
import com.anthropic.core.http.StreamResponse;
import com.anthropic.helpers.MessageAccumulator;
import com.anthropic.models.messages.CacheControlEphemeral;
import com.anthropic.models.messages.ContentBlockParam;
import com.anthropic.models.messages.MessageCreateParams;
import com.anthropic.models.messages.RawMessageStreamEvent;
import com.anthropic.models.messages.TextBlockParam;
import com.anthropic.models.messages.ThinkingConfigEnabled;
import com.anthropic.models.messages.Tool;
import com.anthropic.models.messages.ToolResultBlockParam;
import com.anthropic.models.messages.ToolUnion;
import com.anthropic.models.messages.ToolUseBlockParam;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mewcode.compact.PromptTooLongException;
import com.mewcode.config.ProviderConfig;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.conversation.Message;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

public final class AnthropicClient implements LlmClient {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final CacheControlEphemeral CACHE_CONTROL = CacheControlEphemeral.builder().build();

    private final ProviderConfig config;
    private final String stableSystemPrompt;
    private final com.anthropic.client.AnthropicClient client;

    public AnthropicClient(ProviderConfig config, String systemPrompt) {
        this.config = config;
        this.stableSystemPrompt = systemPrompt;
        var builder = AnthropicOkHttpClient.builder().apiKey(config.apiKey());
        if (config.baseUrl() != null && !config.baseUrl().isBlank()) {
            builder.baseUrl(config.baseUrl());
        }
        this.client = builder.build();
    }

    @Override
    public BlockingQueue<StreamEvent> stream(
            ConversationManager conversation,
            List<ToolDefinition> tools,
            List<String> systemSupplements,
            CancellationToken cancellation) {
        BlockingQueue<StreamEvent> events = new LinkedBlockingQueue<>();
        Thread.ofVirtual().name("mewcode-anthropic-stream")
                .start(() -> request(conversation, tools, systemSupplements, cancellation, events));
        return events;
    }

    private void request(
            ConversationManager conversation,
            List<ToolDefinition> tools,
            List<String> systemSupplements,
            CancellationToken cancellation,
            BlockingQueue<StreamEvent> events) {
        long startedAtNanos = System.nanoTime();
        AtomicReference<StreamResponse<RawMessageStreamEvent>> activeResponse = new AtomicReference<>();
        try (CancellationToken.Registration ignored =
                     cancellation.onCancel(() -> closeQuietly(activeResponse.get()))) {
            var builder = MessageCreateParams.builder()
                    .model(config.model())
                    .maxTokens(4096L)
                    .systemOfTextBlockParams(systemBlocks(systemSupplements));
            if (config.thinking() && conversation.getMessages().stream()
                    .noneMatch(message -> !message.toolCalls().isEmpty() || !message.toolResults().isEmpty())) {
                builder.thinking(ThinkingConfigEnabled.builder().budgetTokens(1024L).build());
            }
            if (!tools.isEmpty()) {
                builder.tools(toAnthropicTools(tools));
            }
            addMessages(builder, conversation.getMessages());

            try (StreamResponse<RawMessageStreamEvent> streamResponse =
                         client.messages().createStreaming(builder.build())) {
                activeResponse.set(streamResponse);
                MessageAccumulator accumulator = MessageAccumulator.create();
                streamResponse.stream().forEach(event -> {
                    if (cancellation.isCancelled()) {
                        return;
                    }
                    accumulator.accumulate(event);
                    event.contentBlockDelta()
                            .filter(delta -> delta.delta().isText())
                            .map(delta -> delta.delta().asText().text())
                            .filter(text -> !text.isEmpty())
                            .ifPresent(text -> events.offer(new StreamEvent.TextDelta(text)));
                });
                if (cancellation.isCancelled()) {
                    return;
                }
                for (var block : accumulator.message().content()) {
                    if (block.isToolUse()) {
                        var toolUse = block.asToolUse();
                        ToolCall call = new ToolCall(
                                toolUse.id(),
                                toolUse.name(),
                                toJson(toolUse._input().convert(Map.class)));
                        events.offer(new StreamEvent.ToolCallComplete(call));
                    }
                }
                var usage = accumulator.message().usage();
                events.offer(new StreamEvent.UsageEvent(
                        new Usage(
                                usage.inputTokens(),
                                usage.outputTokens(),
                                toOptionalLong(usage.cacheReadInputTokens()),
                                toOptionalLong(usage.cacheCreationInputTokens()))));
            } finally {
                activeResponse.set(null);
            }
            emitEnd(events, "end_turn", startedAtNanos);
        } catch (Exception exception) {
            if (!cancellation.isCancelled()) {
                Throwable cause = PromptTooLongException.matches(exception)
                        ? new PromptTooLongException(exception)
                        : exception;
                events.offer(new StreamEvent.Error("模型请求失败：" + safeMessage(exception), cause));
            }
        }
    }

    private List<TextBlockParam> systemBlocks(List<String> supplements) {
        List<TextBlockParam> blocks = new ArrayList<>();
        blocks.add(TextBlockParam.builder()
                .text(stableSystemPrompt)
                .cacheControl(CACHE_CONTROL)
                .build());
        supplements.stream()
                .filter(supplement -> supplement != null && !supplement.isBlank())
                .map(supplement -> TextBlockParam.builder().text(supplement).build())
                .forEach(blocks::add);
        return blocks;
    }

    private static void addMessages(MessageCreateParams.Builder builder, List<Message> messages) {
        for (Message message : messages) {
            switch (message.role()) {
                case USER -> builder.addUserMessage(message.content());
                case ASSISTANT -> {
                    if (message.toolCalls().isEmpty()) {
                        builder.addAssistantMessage(message.content());
                    } else {
                        List<ContentBlockParam> blocks = new ArrayList<>();
                        if (!message.content().isBlank()) {
                            blocks.add(ContentBlockParam.ofText(
                                    TextBlockParam.builder().text(message.content()).build()));
                        }
                        for (ToolCall call : message.toolCalls()) {
                            blocks.add(ContentBlockParam.ofToolUse(ToolUseBlockParam.builder()
                                    .id(call.id())
                                    .name(call.name())
                                    .input(ToolUseBlockParam.Input.builder()
                                            .additionalProperties(toAnthropicJsonMap(parseJson(call.arguments())))
                                            .build())
                                    .build()));
                        }
                        builder.addAssistantMessageOfBlockParams(blocks);
                    }
                }
                case TOOL -> {
                    List<ContentBlockParam> blocks = message.toolResults().stream()
                            .map(result -> ContentBlockParam.ofToolResult(ToolResultBlockParam.builder()
                                    .toolUseId(result.toolCallId())
                                    .content(result.content())
                                    .isError(result.isError())
                                    .build()))
                            .toList();
                    builder.addUserMessageOfBlockParams(blocks);
                }
            }
        }
    }

    private static List<ToolUnion> toAnthropicTools(List<ToolDefinition> definitions) {
        List<ToolUnion> tools = new ArrayList<>();
        for (int index = 0; index < definitions.size(); index++) {
            ToolDefinition definition = definitions.get(index);
            Tool.Builder builder = Tool.builder()
                    .name(definition.name())
                    .description(definition.description())
                    .inputSchema(Tool.InputSchema.builder()
                            .type(JsonValue.from("object"))
                            .properties(Tool.InputSchema.Properties.builder()
                                    .additionalProperties(toAnthropicJsonMap(propertiesOf(definition)))
                                    .build())
                            .required(requiredOf(definition))
                            .build());
            if (index == definitions.size() - 1) {
                builder.cacheControl(CACHE_CONTROL);
            }
            tools.add(ToolUnion.ofTool(builder.build()));
        }
        return List.copyOf(tools);
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> propertiesOf(ToolDefinition definition) {
        Object properties = definition.inputSchema().get("properties");
        return properties instanceof Map<?, ?> map ? (Map<String, Object>) map : Map.of();
    }

    private static List<String> requiredOf(ToolDefinition definition) {
        Object required = definition.inputSchema().get("required");
        if (!(required instanceof List<?> values)) {
            return List.of();
        }
        return values.stream().map(String::valueOf).toList();
    }

    private static Map<String, JsonValue> toAnthropicJsonMap(Map<String, Object> values) {
        return values.entrySet().stream().collect(java.util.stream.Collectors.toMap(
                Map.Entry::getKey,
                entry -> JsonValue.from(entry.getValue()),
                (left, right) -> right,
                java.util.LinkedHashMap::new));
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> parseJson(String json) {
        try {
            return JSON.readValue(json, Map.class);
        } catch (Exception exception) {
            return Map.of();
        }
    }

    private static String toJson(Object value) {
        try {
            return JSON.writeValueAsString(value);
        } catch (Exception exception) {
            return "{}";
        }
    }

    private static OptionalLong toOptionalLong(Optional<Long> value) {
        return value.isPresent() ? OptionalLong.of(value.get()) : OptionalLong.empty();
    }

    private static void emitEnd(BlockingQueue<StreamEvent> events, String reason, long startedAtNanos) {
        long elapsedMillis = (System.nanoTime() - startedAtNanos) / 1_000_000;
        events.offer(new StreamEvent.StreamEnd(reason, elapsedMillis));
    }

    private static void closeQuietly(AutoCloseable closeable) {
        if (closeable == null) {
            return;
        }
        try {
            closeable.close();
        } catch (Exception ignored) {
            // 取消时流可能已经关闭。
        }
    }

    private static String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? "网络或服务异常" : message;
    }
}
