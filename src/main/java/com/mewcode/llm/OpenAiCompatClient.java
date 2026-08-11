package com.mewcode.llm;

import com.mewcode.config.ProviderConfig;
import com.mewcode.conversation.ConversationManager;

import java.util.List;
import java.util.concurrent.BlockingQueue;

/**
 * OpenAI 兼容端点与 OpenAI 协议共享请求格式，仅通过 ProviderConfig 的 base_url 切换服务地址。
 */
public final class OpenAiCompatClient implements LlmClient {
    private final OpenAiClient delegate;

    public OpenAiCompatClient(ProviderConfig config, String systemPrompt) {
        this.delegate = new OpenAiClient(config, systemPrompt);
    }

    @Override
    public BlockingQueue<StreamEvent> stream(
            ConversationManager conversation,
            List<ToolDefinition> tools,
            List<String> systemSupplements,
            CancellationToken cancellation) {
        return delegate.stream(conversation, tools, systemSupplements, cancellation);
    }

    @Override
    public void close() {
        delegate.close();
    }
}
