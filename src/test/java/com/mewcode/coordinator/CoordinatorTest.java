package com.mewcode.coordinator;

import com.mewcode.config.AppConfig;
import com.mewcode.config.FeaturesConfig;
import com.mewcode.config.ProviderConfig;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CoordinatorTest {
    private static final AppConfig DISABLED = new AppConfig(
            List.of(new ProviderConfig("test", "openai", null, "key", "model", false, 0)),
            null,
            new FeaturesConfig(false, false));
    private static final AppConfig ENABLED = new AppConfig(
            List.of(new ProviderConfig("test", "openai", null, "key", "model", false, 0)),
            null,
            new FeaturesConfig(true, false));

    @Test
    void requiresBothConfigurationAndEnvironmentSwitches() {
        assertFalse(Coordinator.isEnabled(DISABLED, null));
        assertFalse(Coordinator.isEnabled(DISABLED, "1"));
        assertFalse(Coordinator.isEnabled(ENABLED, "false"));
        assertTrue(Coordinator.isEnabled(ENABLED, "YES"));
    }

    @Test
    void exposesTheCoordinatorToolSetAndDisciplinePrompt() {
        assertTrue(Coordinator.allowedTools().contains("Agent"));
        assertTrue(Coordinator.allowedTools().contains("bash"));
        assertTrue(Coordinator.systemPromptSuffix().contains("等待队员汇报"));
    }
}
