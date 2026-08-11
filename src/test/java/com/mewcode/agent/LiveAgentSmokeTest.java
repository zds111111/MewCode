package com.mewcode.agent;

import com.mewcode.config.ConfigLoader;
import com.mewcode.config.ProviderConfig;
import com.mewcode.conversation.ConversationManager;
import com.mewcode.llm.LlmClient;
import com.mewcode.permission.PermissionEngine;
import com.mewcode.tool.ToolRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.nio.file.Path;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 显式传入 -Dmewcode.live=true 时才会访问当前配置的真实服务。
 */
@EnabledIfSystemProperty(named = "mewcode.live", matches = "true")
class LiveAgentSmokeTest {
    @Test
    @Timeout(120)
    void readsSpecAndReturnsSummaryThroughConfiguredProvider() throws Exception {
        ProviderConfig provider = ConfigLoader.loadDefault().providers().stream()
                .filter(ProviderConfig::isOpenAiCompatible)
                .findFirst()
                .orElseThrow();
        ConversationManager conversation = new ConversationManager();
        conversation.addUserMessage(
                "Use the read_file tool to read docs/ch3/spec.md, then summarize it in one Chinese sentence.");

        try (LlmClient client = LlmClient.create(
                provider,
                com.mewcode.prompt.PromptBuilder.buildStableSystemPrompt())) {
            BlockingQueue<AgentEvent> events = new Agent(
                    client,
                    ToolRegistry.createDefault(),
                    PermissionEngine.create(Path.of(""))).run(conversation);
            boolean readStarted = false;
            boolean completed = false;
            StringBuilder reply = new StringBuilder();
            while (true) {
                AgentEvent event = events.poll(90, TimeUnit.SECONDS);
                assertTrue(event != null, "真实服务未在超时时间内返回");
                if (event instanceof AgentEvent.ToolStarted started && "read_file".equals(started.name())) {
                    readStarted = true;
                } else if (event instanceof AgentEvent.Text text) {
                    reply.append(text.delta());
                } else if (event instanceof AgentEvent.Failed failed) {
                    throw new AssertionError("Agent 失败：" + failed.message());
                } else if (event instanceof AgentEvent.Done) {
                    completed = true;
                    break;
                }
            }
            assertTrue(readStarted, "模型未调用 read_file");
            assertTrue(completed);
            assertFalse(reply.isEmpty());
        }
    }
}
