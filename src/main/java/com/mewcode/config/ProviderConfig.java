package com.mewcode.config;

public record ProviderConfig(
        String name,
        String protocol,
        String baseUrl,
        String apiKey,
        String model,
        boolean thinking,
        int contextWindow) {

    public ProviderConfig(
            String name,
            String protocol,
            String baseUrl,
            String apiKey,
            String model,
            boolean thinking) {
        this(name, protocol, baseUrl, apiKey, model, thinking, 0);
    }

    public boolean isAnthropic() {
        return "anthropic".equals(protocol);
    }

    public boolean isOpenAiCompatible() {
        return "openai".equals(protocol) || "openai-compat".equals(protocol);
    }

    public int effectiveContextWindow() {
        if (contextWindow > 0) {
            return contextWindow;
        }
        return isOpenAiCompatible()
                ? ProtocolDefaults.DEFAULT_OPENAI_CONTEXT_WINDOW
                : ProtocolDefaults.DEFAULT_ANTHROPIC_CONTEXT_WINDOW;
    }

    /** 复制当前 Provider 配置，仅替换 provider 原生模型 ID。 */
    public ProviderConfig withModel(String nextModel) {
        if (nextModel == null || nextModel.isBlank() || "inherit".equalsIgnoreCase(nextModel.strip())) {
            throw new IllegalArgumentException("模型 ID 必须是非空 provider 原生模型 ID");
        }
        return new ProviderConfig(name, protocol, baseUrl, apiKey, nextModel.strip(), thinking, contextWindow);
    }
}
