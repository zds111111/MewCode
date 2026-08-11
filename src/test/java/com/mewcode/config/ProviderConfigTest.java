package com.mewcode.config;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class ProviderConfigTest {
    @Test
    void withModelRetainsProviderConnectionSettings() {
        ProviderConfig original = new ProviderConfig(
                "main", "openai-compat", "https://example.test/v1", "secret", "old-model", true, 1234);
        ProviderConfig copy = original.withModel("new-model");

        assertEquals("new-model", copy.model());
        assertEquals(original.protocol(), copy.protocol());
        assertEquals(original.baseUrl(), copy.baseUrl());
        assertEquals(original.apiKey(), copy.apiKey());
        assertEquals(original.contextWindow(), copy.contextWindow());
        assertThrows(IllegalArgumentException.class, () -> original.withModel("inherit"));
    }
}
