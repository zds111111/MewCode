package com.mewcode.config;

/** Team 与协调器相关的可选功能开关。 */
public record FeaturesConfig(boolean coordinatorMode, boolean forkTeammate) {
    public static FeaturesConfig defaults() {
        return new FeaturesConfig(false, false);
    }
}
