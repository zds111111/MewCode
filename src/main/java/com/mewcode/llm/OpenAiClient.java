package com.mewcode.llm;

import com.openai.client.OpenAIClient;
import com.openai.client.okhttp.OpenAIOkHttpClient;
import com.openai.core.JsonValue;
import com.openai.core.http.StreamResponse;
import com.openai.errors.OpenAIServiceException;
import com.openai.helpers.ChatCompletionAccumulator;
import com.openai.models.FunctionDefinition;
import com.openai.models.FunctionParameters;
import com.openai.models.chat.completions.ChatCompletionAssistantMessageParam;
import com.openai.models.chat.completions.ChatCompletionFunctionTool;
import com.openai.models.chat.completions.ChatCompletionChunk;
import com.openai.models.chat.completions.ChatCompletionCreateParams;
import com.openai.models.chat.completions.ChatCompletionMessageFunctionToolCall;
import com.openai.models.chat.completions.ChatCompletionMessageParam;
import com.openai.models.chat.completions.ChatCompletionMessageToolCall;
import com.openai.models.chat.completions.ChatCompletionTool;
import com.openai.models.chat.completions.ChatCompletionToolMessageParam;
import com.openai.models.chat.completions.ChatCompletionStreamOptions;
import com.mewcode.compact.PromptTooLongException;
import com.mewcode.config.ProviderConfig;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.conversation.Message;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;

public final class OpenAiClient implements LlmClient {
    private final ProviderConfig config;
    private final String stableSystemPrompt;
    private final OpenAIClient client;

    public OpenAiClient(ProviderConfig config, String systemPrompt) {
        this.config = config;
        this.stableSystemPrompt = systemPrompt;
        var builder = OpenAIOkHttpClient.builder().apiKey(config.apiKey());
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
        Thread.ofVirtual().name("mewcode-openai-stream")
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
        AtomicReference<StreamResponse<ChatCompletionChunk>> activeResponse = new AtomicReference<>();
        try (CancellationToken.Registration ignored =
                     cancellation.onCancel(() -> closeQuietly(activeResponse.get()))) {
            var builder = ChatCompletionCreateParams.builder()
                    .model(config.model())
                    .addSystemMessage(stableSystemPrompt)
                    .streamOptions(ChatCompletionStreamOptions.builder().includeUsage(true).build());
            systemSupplements.stream()
                    .filter(supplement -> supplement != null && !supplement.isBlank())
                    .forEach(builder::addSystemMessage);
            if (!tools.isEmpty()) {
                builder.tools(toOpenAiTools(tools));
            }
            addMessages(builder, conversation.getMessages());

            try (StreamResponse<ChatCompletionChunk> streamResponse =
                         client.chat().completions().createStreaming(builder.build())) {
                activeResponse.set(streamResponse);
                ChatCompletionAccumulator accumulator = ChatCompletionAccumulator.create();
                streamResponse.stream().forEach(chunk -> {
                    if (cancellation.isCancelled()) {
                        return;
                    }
                    accumulator.accumulate(chunk);
                    chunk.choices().stream()
                            .flatMap(choice -> choice.delta().content().stream())
                            .filter(text -> !text.isEmpty())
                            .forEach(text -> events.offer(new StreamEvent.TextDelta(text)));
                });
                if (cancellation.isCancelled()) {
                    return;
                }
                if (!accumulator.chatCompletion().choices().isEmpty()) {
                    var message = accumulator.chatCompletion().choices().getFirst().message();
                    for (ChatCompletionMessageToolCall call : message.toolCalls().orElse(List.of())) {
                        var function = call.asFunction();
                        events.offer(new StreamEvent.ToolCallComplete(new ToolCall(
                                function.id(),
                                function.function().name(),
                                function.function().arguments())));
                    }
                }
                accumulator.chatCompletion().usage().ifPresent(usage -> events.offer(
                        new StreamEvent.UsageEvent(
                                new Usage(
                                        usage.promptTokens(),
                                        usage.completionTokens(),
                                        toOptionalLong(usage.promptTokensDetails()
                                                .flatMap(details -> details.cachedTokens())),
                                        toOptionalLong(usage.promptTokensDetails()
                                                .flatMap(details -> details.cacheWriteTokens()))))));
            } finally {
                activeResponse.set(null);
            }
            emitEnd(events, "stop", startedAtNanos);
        } catch (Exception exception) {
            if (!cancellation.isCancelled()) {
                Throwable cause = PromptTooLongException.matches(exception)
                        ? new PromptTooLongException(exception)
                        : exception;
                events.offer(new StreamEvent.Error("模型请求失败：" + safeMessage(exception), cause));
            }
        }
    }

    private static void addMessages(ChatCompletionCreateParams.Builder builder, List<Message> messages) {
        for (Message message : messages) {
            switch (message.role()) {
                case USER -> builder.addUserMessage(message.content());
                case ASSISTANT -> {
                    if (message.toolCalls().isEmpty()) {
                        builder.addAssistantMessage(message.content());
                    } else {
                        List<ChatCompletionMessageToolCall> calls = message.toolCalls().stream()
                                .map(call -> ChatCompletionMessageToolCall.ofFunction(
                                        ChatCompletionMessageFunctionToolCall.builder()
                                                .id(call.id())
                                                .function(ChatCompletionMessageFunctionToolCall.Function.builder()
                                                        .name(call.name())
                                                        .arguments(call.arguments())
                                                        .build())
                                                .build()))
                                .toList();
                        builder.addMessage(ChatCompletionAssistantMessageParam.builder()
                                .content(message.content())
                                .toolCalls(calls)
                                .build());
                    }
                }
                case TOOL -> message.toolResults().forEach(result -> builder.addMessage(
                        ChatCompletionToolMessageParam.builder()
                                .toolCallId(result.toolCallId())
                                .content(result.content())
                                .build()));
            }
        }
    }

    private static List<ChatCompletionTool> toOpenAiTools(List<ToolDefinition> definitions) {
        return definitions.stream()
                .map(definition -> ChatCompletionTool.ofFunction(ChatCompletionFunctionTool.builder()
                        .function(FunctionDefinition.builder()
                                .name(definition.name())
                                .description(definition.description())
                                .parameters(FunctionParameters.builder()
                                        .additionalProperties(toOpenAiJsonMap(definition.inputSchema()))
                                        .build())
                                .build())
                        .build()))
                .toList();
    }

    private static Map<String, JsonValue> toOpenAiJsonMap(Map<String, Object> values) {
        return values.entrySet().stream().collect(java.util.stream.Collectors.toMap(
                Map.Entry::getKey,
                entry -> JsonValue.from(entry.getValue()),
                (left, right) -> right,
                java.util.LinkedHashMap::new));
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
        if (exception instanceof OpenAIServiceException serviceException) {
            return switch (serviceException.statusCode()) {
                case 401 -> "HTTP 401：API Key 无效，或该 Key 没有访问权限";
                case 403 -> "HTTP 403：当前 API Key 没有访问该模型的权限";
                case 404 -> "HTTP 404：模型或 API 地址不存在，请检查 model 和 base_url";
                case 429 -> "HTTP 429：请求过于频繁，或 API 账户没有可用额度";
                default -> "HTTP " + serviceException.statusCode() + "："
                        + serviceException.type().orElse("服务端拒绝了请求");
            };
        }
        String message = exception.getMessage();
        return message == null || message.isBlank() || "Request failed".equals(message)
                ? "网络请求失败，请检查网络、base_url 和 API 配置"
                : message;
    }
}
