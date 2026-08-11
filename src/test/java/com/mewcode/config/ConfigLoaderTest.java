package com.mewcode.config;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ConfigLoaderTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void loadsProviders() throws IOException {
        Path config = write("""
                providers:
                  - name: Claude
                    protocol: anthropic
                    model: claude-test
                    api_key: test-key
                    thinking: true
                """);

        AppConfig appConfig = ConfigLoader.load(config);

        assertEquals(1, appConfig.providers().size());
        assertEquals("Claude", appConfig.providers().get(0).name());
        assertTrue(appConfig.providers().get(0).thinking());
    }

    @Test
    void rejectsMissingApiKey() throws IOException {
        Path config = write("""
                providers:
                  - name: Claude
                    protocol: anthropic
                    model: claude-test
                """);

        ConfigException exception = assertThrows(ConfigException.class, () -> ConfigLoader.load(config));

        assertEquals("providers[0].api_key 不能为空", exception.getMessage());
    }

    @Test
    void rejectsUnsupportedProtocol() throws IOException {
        Path config = write("""
                providers:
                  - name: Unknown
                    protocol: custom
                    model: model
                    api_key: key
                """);

        ConfigException exception = assertThrows(ConfigException.class, () -> ConfigLoader.load(config));

        assertTrue(exception.getMessage().contains("protocol"));
    }

    @Test
    void defaultsThinkingToFalse() throws IOException {
        Path config = write("""
                providers:
                  - name: OpenAI
                    protocol: openai
                    model: model
                    api_key: key
                """);

        assertFalse(ConfigLoader.load(config).providers().get(0).thinking());
    }

    @Test
    void readsConfiguredContextWindowAndUsesProtocolDefaults() throws IOException {
        Path config = write("""
                providers:
                  - name: Claude
                    protocol: anthropic
                    model: claude-test
                    api_key: test-key
                    context_window: 80000
                  - name: OpenAI
                    protocol: openai
                    model: gpt-test
                    api_key: test-key
                """);

        var providers = ConfigLoader.load(config).providers();

        assertEquals(80_000, providers.getFirst().contextWindow());
        assertEquals(80_000, providers.getFirst().effectiveContextWindow());
        assertEquals(128_000, providers.get(1).effectiveContextWindow());
    }

    @Test
    void readsOptionalSubAgentBackgroundSwitch() throws IOException {
        Path config = write("""
                enableSubAgentBackground: false
                providers:
                  - name: OpenAI
                    protocol: openai
                    model: model
                    api_key: key
                """);

        assertFalse(ConfigLoader.load(config).effectiveEnableSubAgentBackground());
    }

    @Test
    void readsTeamFeatureFlags() throws IOException {
        Path config = write("""
                features:
                  coordinator_mode: true
                  fork_teammate: false
                providers:
                  - name: OpenAI
                    protocol: openai
                    model: model
                    api_key: key
                """);

        FeaturesConfig features = ConfigLoader.load(config).features();

        assertTrue(features.coordinatorMode());
        assertFalse(features.forkTeammate());
    }

    @Test
    void findsProjectRootFromAChildDirectory() throws IOException {
        Path projectRoot = temporaryDirectory.resolve("project");
        Files.createDirectories(projectRoot.resolve(".mewcode"));
        Files.writeString(projectRoot.resolve(".mewcode").resolve("config.yaml"), """
                providers:
                  - name: test
                    protocol: openai-compat
                    api_key: test-key
                    model: test-model
                """);

        Path child = projectRoot.resolve("src").resolve("main");
        Files.createDirectories(child);

        assertEquals(projectRoot, ConfigLoader.findProjectRoot(child));
    }

    private Path write(String content) throws IOException {
        Path path = temporaryDirectory.resolve("config.yaml");
        Files.writeString(path, content);
        return path;
    }
}
