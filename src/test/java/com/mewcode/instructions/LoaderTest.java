package com.mewcode.instructions;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LoaderTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void loadsThreeLevelsInPriorityOrderAndExpandsIncludes() throws Exception {
        Path project = temporaryDirectory.resolve("project");
        Path home = temporaryDirectory.resolve("home");
        Files.createDirectories(project.resolve(".mewcode").resolve("rules"));
        Files.createDirectories(home.resolve(".mewcode"));
        Files.writeString(project.resolve("MEWCODE.md"), "项目根\n@include .mewcode/rules/style.md");
        Files.writeString(project.resolve(".mewcode").resolve("rules").resolve("style.md"), "代码使用中文注释");
        Files.writeString(project.resolve(".mewcode").resolve("MEWCODE.md"), "项目配置");
        Files.writeString(home.resolve(".mewcode").resolve("MEWCODE.md"), "用户偏好");

        String instructions = new Loader(project, home).load();

        assertBefore(instructions, "项目根", "代码使用中文注释");
        assertBefore(instructions, "代码使用中文注释", "项目配置");
        assertBefore(instructions, "项目配置", "用户偏好");
    }

    @Test
    void stopsAtFiveLevelsAndDetectsCyclesAndEscapes() throws Exception {
        Path project = temporaryDirectory.resolve("project");
        Path home = temporaryDirectory.resolve("home");
        Files.createDirectories(project);
        Files.createDirectories(home.resolve(".mewcode"));
        for (int index = 1; index <= 6; index++) {
            Path file = project.resolve("level" + index + ".md");
            String content = index == 6 ? "第六层内容" : "@include level%d.md".formatted(index + 1);
            Files.writeString(file, content);
        }
        Files.writeString(project.resolve("MEWCODE.md"), "@include level1.md\n@include cycle-a.md\n@include ../outside.md");
        Files.writeString(project.resolve("cycle-a.md"), "@include cycle-b.md");
        Files.writeString(project.resolve("cycle-b.md"), "@include cycle-a.md");
        Files.writeString(temporaryDirectory.resolve("outside.md"), "不应加载");

        String instructions = new Loader(project, home).load();

        assertTrue(instructions.contains("超过最大嵌套深度"));
        assertFalse(instructions.contains("第六层内容"));
        assertTrue(instructions.contains("检测到环路"));
        assertTrue(instructions.contains("路径超出允许范围"));
        assertFalse(instructions.contains("不应加载"));
    }

    @Test
    void skipsMissingAndBinaryIncludedFiles() throws Exception {
        Path project = temporaryDirectory.resolve("project");
        Path home = temporaryDirectory.resolve("home");
        Files.createDirectories(project);
        Files.createDirectories(home.resolve(".mewcode"));
        Files.writeString(project.resolve("MEWCODE.md"), "@include missing.md\n@include binary.dat");
        Files.write(project.resolve("binary.dat"), new byte[] {'a', 0, 'b'});

        String instructions = new Loader(project, home).load();

        assertTrue(instructions.contains("二进制文件不可读取"));
        assertFalse(instructions.contains("missing.md"));
    }

    private static void assertBefore(String text, String first, String second) {
        assertTrue(text.indexOf(first) < text.indexOf(second), first + " 应位于 " + second + " 前");
    }
}
