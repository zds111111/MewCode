package com.mewcode.llm;

import com.mewcode.config.ProviderConfig;
import com.mewcode.conversation.ConversationManager;

import java.util.List;
import java.util.concurrent.BlockingQueue;

public interface LlmClient extends AutoCloseable {
    BlockingQueue<StreamEvent> stream(
            ConversationManager conversation,
            List<ToolDefinition> tools,
            List<String> systemSupplements,
            CancellationToken cancellation);

    default BlockingQueue<StreamEvent> stream(
            ConversationManager conversation,
            List<ToolDefinition> tools,
            String systemSuffix,
            CancellationToken cancellation) {
        List<String> supplements = systemSuffix == null || systemSuffix.isBlank()
                ? List.of()
                : List.of(systemSuffix);
        return stream(conversation, tools, supplements, cancellation);
    }

    default BlockingQueue<StreamEvent> stream(
            ConversationManager conversation,
            List<ToolDefinition> tools) {
        return stream(conversation, tools, List.of(), new CancellationToken());
    }

    default BlockingQueue<StreamEvent> stream(ConversationManager conversation) {
        return stream(conversation, List.of());
    }

    @Override
    default void close() {
    }

    static LlmClient create(ProviderConfig config, String systemPrompt) {
        return switch (config.protocol()) {
            case "anthropic" -> new AnthropicClient(config, systemPrompt);
            case "openai" -> new OpenAiClient(config, systemPrompt);
            case "openai-compat" -> new OpenAiCompatClient(config, systemPrompt);
            default -> throw new IllegalArgumentException("不支持的协议：" + config.protocol());
        };
    }
}
