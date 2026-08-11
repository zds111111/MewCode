package com.mewcode.config;

import java.util.List;

public record AppConfig(
        List<ProviderConfig> providers,
        Boolean enableSubAgentBackground,
        FeaturesConfig features) {
    public AppConfig {
        providers = List.copyOf(providers);
        features = features == null ? FeaturesConfig.defaults() : features;
    }

    public AppConfig(List<ProviderConfig> providers) {
        this(providers, null, FeaturesConfig.defaults());
    }

    public AppConfig(List<ProviderConfig> providers, Boolean enableSubAgentBackground) {
        this(providers, enableSubAgentBackground, FeaturesConfig.defaults());
    }

    /** 缺省开启后台子 Agent，便于 Fork 和长任务并行执行。 */
    public boolean effectiveEnableSubAgentBackground() {
        return enableSubAgentBackground == null || enableSubAgentBackground;
    }
}
