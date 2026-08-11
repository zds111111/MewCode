package com.mewcode.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.mewcode.agent.SessionRuntime;
import com.mewcode.compact.ContextCompactor;
import com.mewcode.compact.state.SessionContext;
import com.mewcode.conversation.Message;
import com.mewcode.llm.ToolResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BasicToolsTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void searchIsDeterministicAndWeatherUsesRealtimeServiceResponses() {
        SearchTool search = new SearchTool();
        ToolExecutionResult first = search.execute(arguments("query", "MewCode"));
        ToolExecutionResult second = search.execute(arguments("query", "MewCode"));

        assertFalse(first.isError());
        assertEquals(first.content(), second.content());
        assertTrue(first.content().contains("终端 AI 编程助手"));

        AtomicInteger requests = new AtomicInteger();
        WeatherTool weather = new WeatherTool(uri -> {
            if (requests.getAndIncrement() == 0) {
                assertTrue(uri.toString().contains("geocoding-api.open-meteo.com"));
                return """
                        {"results":[{"name":"北京","country":"中国","latitude":39.9042,"longitude":116.4074}]}
                        """;
            }
            assertTrue(uri.toString().contains("api.open-meteo.com"));
            assertTrue(uri.toString().contains("current=temperature_2m"));
            return """
                    {"timezone_abbreviation":"CST","current":{"time":"2026-08-07T12:00","temperature_2m":30.5,
                    "apparent_temperature":32.1,"relative_humidity_2m":65,"precipitation":0.2,
                    "weather_code":61,"wind_speed_10m":12.3}}
                    """;
        });
        ToolExecutionResult beijing = weather.execute(arguments("city", "北京"));

        assertFalse(beijing.isError());
        assertEquals(2, requests.get());
        assertTrue(beijing.content().contains("\"condition\":\"雨\""));
        assertTrue(beijing.content().contains("\"temperature_celsius\":30.5"));
    }

    @Test
    void weatherReturnsControlledErrorsForUnknownCitiesAndServiceFailures() {
        WeatherTool unknownCity = new WeatherTool(uri -> "{\"results\":[]}");
        WeatherTool unavailable = new WeatherTool(uri -> {
            throw new java.io.IOException("连接超时");
        });

        ToolExecutionResult unknown = unknownCity.execute(arguments("city", "火星"));
        ToolExecutionResult failed = unavailable.execute(arguments("city", "北京"));

        assertTrue(unknown.isError());
        assertTrue(unknown.content().contains("未找到城市"));
        assertTrue(failed.isError());
        assertTrue(failed.content().contains("实时天气查询失败"));
    }

    @Test
    void todoUsesTheActiveSessionAndValidatesArguments() throws Exception {
        TodoTool tool = new TodoTool();
        SessionContext first = SessionContext.create(temporaryDirectory.resolve("first"));
        SessionContext second = SessionContext.create(temporaryDirectory.resolve("second"));

        String id;
        try (ToolContext.Scope ignored = ToolContext.activate(ToolContext.root().withSession(first))) {
            ToolExecutionResult added = tool.execute(arguments("action", "add", "content", "明天带伞"));
            assertFalse(added.isError(), added.content());
            id = ToolSupport.JSON.readTree(added.content()).path("todo").path("id").asText();
            assertFalse(id.isBlank());
            assertTrue(tool.execute(arguments("action", "list")).content().contains("明天带伞"));
            assertFalse(tool.execute(arguments("action", "complete", "id", id)).isError());
        }
        try (ToolContext.Scope ignored = ToolContext.activate(ToolContext.root().withSession(second))) {
            ToolExecutionResult listed = tool.execute(arguments("action", "list"));
            assertFalse(listed.isError());
            assertTrue(ToolSupport.JSON.readTree(listed.content()).path("todos").isEmpty());
        }
        assertTrue(tool.execute(arguments("action", "list")).isError());
        try (ToolContext.Scope ignored = ToolContext.activate(ToolContext.root().withSession(first))) {
            assertTrue(tool.execute(arguments("action", "unknown")).isError());
            assertTrue(tool.execute(arguments("action", "complete")).isError());
        }
    }

    @Test
    void todoRemainsAvailableAfterLargeToolResultsAreOffloaded() throws Exception {
        TodoTool tool = new TodoTool();
        SessionRuntime runtime = SessionRuntime.create(temporaryDirectory, 200_000);
        ToolContext context = ToolContext.root().withSession(runtime.session());
        try (ToolContext.Scope ignored = ToolContext.activate(context)) {
            assertFalse(tool.execute(arguments("action", "add", "content", "压缩后仍可找到")).isError());

            List<Message> compacted = ContextCompactor.offloadAndSnip(
                    List.of(new Message(
                            Message.Role.TOOL,
                            "",
                            List.of(),
                            List.of(new ToolResult("large-result", "x".repeat(60_000), false)))),
                    runtime);

            assertTrue(compacted.getFirst().toolResults().getFirst().content().contains("[content offloaded]"));
            ToolExecutionResult listed = tool.execute(arguments("action", "list"));
            assertFalse(listed.isError(), listed.content());
            assertTrue(listed.content().contains("压缩后仍可找到"));
        }
    }

    private static JsonNode arguments(String... fields) {
        var node = ToolSupport.JSON.createObjectNode();
        for (int index = 0; index < fields.length; index += 2) {
            node.put(fields[index], fields[index + 1]);
        }
        return node;
    }
}
