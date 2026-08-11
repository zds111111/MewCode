package com.mewcode.tool;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RegistryTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void definitionsReturnsDefaultToolsInStableOrder() {
        ToolRegistry registry = ToolRegistry.createDefault();

        assertEquals(List.of(
                        "read_file", "write_file", "edit_file", "bash", "glob", "grep",
                        "calculator", "search", "weather", "todo"),
                registry.definitions().stream().map(definition -> definition.name()).toList());
        assertTrue(registry.get("read_file").isPresent());
        assertTrue(registry.get("missing").isEmpty());
    }

    @Test
    void basicToolsExposeObjectSchemas() {
        ToolRegistry registry = ToolRegistry.createDefault();

        for (String name : List.of("calculator", "search", "weather", "todo")) {
            var definition = registry.get(name).orElseThrow();
            assertFalse(definition.description().isBlank());
            assertEquals("object", definition.schema().get("type"));
        }
    }

    @Test
    void definitionsReinforceToolSelectionAndReadBeforeEditRules() {
        ToolRegistry registry = ToolRegistry.createDefault();
        var descriptions = registry.definitions().stream()
                .collect(java.util.stream.Collectors.toMap(
                        definition -> definition.name(),
                        definition -> definition.description()));

        assertTrue(descriptions.get("glob").contains("优先使用此工具"));
        assertTrue(descriptions.get("grep").contains("优先使用此工具"));
        assertTrue(descriptions.get("read_file").contains("编辑或写入已有文件前"));
        assertTrue(descriptions.get("write_file").contains("目标文件已存在"));
        assertTrue(descriptions.get("edit_file").contains("修改已有文件前必须先读取"));
        assertTrue(descriptions.get("bash").contains("没有合适专用工具时才使用"));
    }

    @Test
    void readOnlyDefinitionsKeepRegistrationOrder() {
        ToolRegistry registry = ToolRegistry.createDefault();

        assertEquals(List.of("read_file", "glob", "grep", "calculator", "search", "weather"),
                registry.readOnlyDefinitions().stream().map(definition -> definition.name()).toList());
        assertTrue(registry.isReadOnly("read_file"));
        assertFalse(registry.isReadOnly("bash"));
        assertFalse(registry.isReadOnly("missing"));
    }

    @Test
    void readFileReturnsLineNumbersAndMissingIsError() throws Exception {
        Path file = temporaryDirectory.resolve("note.txt");
        Files.writeString(file, "第一行\n第二行\n");
        ToolRegistry registry = ToolRegistry.createDefault();

        ToolExecutionResult existing = registry.execute("read_file", "{\"path\":\"" + escaped(file) + "\"}");
        ToolExecutionResult missing = registry.execute(
                "read_file", "{\"path\":\"" + escaped(temporaryDirectory.resolve("missing.txt")) + "\"}");

        assertFalse(existing.isError());
        assertTrue(existing.content().contains("     1\t第一行"));
        assertTrue(missing.isError());
        assertTrue(missing.content().contains("文件不存在"));
    }

    @Test
    void redactsApiKeysFromAllToolResults() throws Exception {
        Path config = temporaryDirectory.resolve("config.yaml");
        Files.writeString(config, """
                api_key: top-secret-key
                API_KEY=another-secret
                {"apiKey":"json-secret"}
                Authorization: Bearer bearer-secret
                """);
        ToolRegistry registry = ToolRegistry.createDefault();

        ToolExecutionResult result = registry.execute(
                "read_file", "{\"path\":\"" + escaped(config) + "\"}");

        assertFalse(result.content().contains("top-secret-key"));
        assertFalse(result.content().contains("another-secret"));
        assertFalse(result.content().contains("json-secret"));
        assertFalse(result.content().contains("bearer-secret"));
        assertTrue(result.content().contains("[REDACTED]"));
    }

    @Test
    void readFileTruncatesLargeInput() throws Exception {
        Path file = temporaryDirectory.resolve("large.txt");
        Files.writeString(file, "line\n".repeat(2001));
        ToolRegistry registry = ToolRegistry.createDefault();

        ToolExecutionResult result = registry.execute("read_file", "{\"path\":\"" + escaped(file) + "\"}");

        assertFalse(result.isError());
        assertTrue(result.content().endsWith("[truncated]"));
    }

    @Test
    void writeFileCreatesNestedDirectories() throws Exception {
        ToolRegistry registry = ToolRegistry.createDefault();
        Path file = temporaryDirectory.resolve("a").resolve("b").resolve("note.txt");

        ToolExecutionResult result = registry.execute(
                "write_file", "{\"path\":\"" + escaped(file) + "\",\"content\":\"hello\"}");

        assertFalse(result.isError());
        assertEquals("hello", Files.readString(file));
    }

    @Test
    void writeAndEditAcceptEmptyContent() throws Exception {
        ToolRegistry registry = ToolRegistry.createDefault();
        Path file = temporaryDirectory.resolve("empty.txt");
        Files.writeString(file, "delete me");

        ToolExecutionResult write = registry.execute(
                "write_file", "{\"path\":\"" + escaped(file) + "\",\"content\":\"\"}");
        ToolExecutionResult edit = registry.execute(
                "edit_file", editArguments(file, "", ""));

        assertFalse(write.isError());
        assertEquals("", Files.readString(file));
        assertTrue(edit.isError());
    }

    @Test
    void editFileDistinguishesZeroOneAndMultipleMatches() throws Exception {
        ToolRegistry registry = ToolRegistry.createDefault();
        Path file = temporaryDirectory.resolve("edit.txt");
        Files.writeString(file, "alpha beta alpha");

        ToolExecutionResult none = registry.execute(
                "edit_file", editArguments(file, "missing", "next"));
        ToolExecutionResult multiple = registry.execute(
                "edit_file", editArguments(file, "alpha", "next"));
        ToolExecutionResult one = registry.execute(
                "edit_file", editArguments(file, "beta", "next"));

        assertTrue(none.isError());
        assertTrue(none.content().contains("未找到匹配"));
        assertTrue(multiple.isError());
        assertTrue(multiple.content().contains("匹配到 2 处"));
        assertFalse(one.isError());
        assertEquals("alpha next alpha", Files.readString(file));
    }

    @Test
    void bashReturnsOutputAndTimesOut() {
        BashTool normal = new BashTool(Duration.ofSeconds(2), temporaryDirectory);
        BashTool shortTimeout = new BashTool(Duration.ofMillis(100), temporaryDirectory);

        ToolExecutionResult output = normal.execute(ToolSupport.JSON.createObjectNode().put("command", "echo hi"));
        ToolExecutionResult unicode = normal.execute(
                ToolSupport.JSON.createObjectNode().put("command", "echo 中文输出"));
        String slowCommand = System.getProperty("os.name", "").toLowerCase().contains("win")
                ? "ping -n 6 127.0.0.1 > nul"
                : "sleep 5";
        ToolExecutionResult timeout = shortTimeout.execute(
                ToolSupport.JSON.createObjectNode().put("command", slowCommand));

        assertFalse(output.isError());
        assertTrue(output.content().contains("hi"));
        assertFalse(unicode.isError());
        assertTrue(unicode.content().contains("中文输出"), unicode.content());
        assertTrue(timeout.isError());
        assertTrue(timeout.content().contains("命令超时"));
    }

    @Test
    void bashNonZeroExitIsAnErrorResult() {
        BashTool tool = new BashTool(Duration.ofSeconds(2), temporaryDirectory);
        String command = System.getProperty("os.name", "").toLowerCase().contains("win")
                ? "cmd /C exit 7"
                : "exit 7";

        ToolExecutionResult result = tool.execute(ToolSupport.JSON.createObjectNode().put("command", command));

        assertTrue(result.isError());
        assertTrue(result.content().contains("exit_code: 7"));
    }

    @Test
    void globAndGrepFindMatches() throws Exception {
        Path source = temporaryDirectory.resolve("src").resolve("Demo.java");
        Path topLevel = temporaryDirectory.resolve("README.md");
        Files.createDirectories(source.getParent());
        Files.writeString(source, "class Demo { String marker = \"needle\"; }");
        Files.writeString(topLevel, "top level");

        GlobTool glob = new GlobTool(temporaryDirectory);
        GrepTool grep = new GrepTool(temporaryDirectory);

        ToolExecutionResult globResult = glob.execute(ToolSupport.JSON.createObjectNode().put("pattern", "**/*.java"));
        ToolExecutionResult currentDirectory = glob.execute(ToolSupport.JSON.createObjectNode().put("pattern", "."));
        ToolExecutionResult grepResult = grep.execute(ToolSupport.JSON.createObjectNode().put("pattern", "needle"));

        assertFalse(globResult.isError());
        assertTrue(globResult.content().contains("src/Demo.java"));
        assertFalse(currentDirectory.isError());
        assertTrue(currentDirectory.content().contains("README.md"));
        assertFalse(grepResult.isError());
        assertTrue(grepResult.content().contains("src/Demo.java:1:"));
    }

    @Test
    void globMarksResultLimit() throws Exception {
        Path source = temporaryDirectory.resolve("source");
        Files.createDirectories(source);
        for (int index = 0; index < 101; index++) {
            Files.writeString(source.resolve("File%d.java".formatted(index)), "class File {}");
        }

        ToolExecutionResult result = new GlobTool(temporaryDirectory)
                .execute(ToolSupport.JSON.createObjectNode().put("pattern", "**/*.java"));

        assertFalse(result.isError());
        assertTrue(result.content().endsWith("[truncated]"));
    }

    private static String editArguments(Path file, String oldString, String newString) {
        return "{\"path\":\"%s\",\"old_string\":\"%s\",\"new_string\":\"%s\"}"
                .formatted(escaped(file), oldString, newString);
    }

    private static String escaped(Path path) {
        return path.toString().replace("\\", "\\\\");
    }
}
