package com.mewcode.skill;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkillCatalogTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void loadsMarkdownMetadataAndUsesBodyForMissingDescription() throws Exception {
        Path skillDirectory = writeSkill("release notes", """
                ---
                context: fork
                fork_context: recent
                tags: [git, release]
                ---
                # 标题

                整理本次发布说明。
                """);
        SkillCatalog catalog = new SkillCatalog();

        catalog.loadFromDirectory(skillDirectory.getParent());

        SkillCatalog.SkillMeta meta = catalog.list().getFirst();
        assertEquals("release-notes", meta.name());
        assertEquals("整理本次发布说明。", meta.description());
        assertEquals("fork", meta.mode());
        assertEquals("recent", meta.forkContext());
        assertEquals(java.util.List.of("git", "release"), meta.tags());
    }

    @Test
    void prefersSeparatedYamlAndPromptLayout() throws Exception {
        Path directory = temporaryDirectory.resolve("skills").resolve("demo");
        Files.createDirectories(directory);
        Files.writeString(directory.resolve("skill.yaml"), """
                name: demo
                description: yaml description
                mode: inline
                """);
        Files.writeString(directory.resolve("prompt.md"), "来自 prompt.md 的正文");
        Files.writeString(directory.resolve("SKILL.md"), """
                ---
                name: ignored
                ---
                此文件不应被选择。
                """);
        SkillCatalog catalog = new SkillCatalog();

        catalog.loadFromDirectory(directory.getParent());

        SkillCatalog.Skill skill = catalog.getFull("demo").orElseThrow();
        assertEquals("yaml description", skill.meta().description());
        assertEquals("来自 prompt.md 的正文", skill.promptBody());
    }

    @Test
    void projectTierOverridesUserTierAndGetFullReloadsBody() throws Exception {
        String previousHome = System.getProperty("user.home");
        Path userHome = temporaryDirectory.resolve("home");
        Path project = temporaryDirectory.resolve("project");
        try {
            System.setProperty("user.home", userHome.toString());
            writeSkill(userHome.resolve(".mewcode").resolve("skills"), "demo", """
                    ---
                    name: demo
                    description: user
                    ---
                    user body
                    """);
            Path projectSkill = writeSkill(project.resolve(".mewcode").resolve("skills"), "demo", """
                    ---
                    name: demo
                    description: project
                    ---
                    project body
                    """);
            SkillCatalog catalog = new SkillCatalog();

            catalog.loadCatalog(project);
            assertEquals("project", catalog.get("demo").orElseThrow().meta().description());
            assertEquals("project body", catalog.getFull("demo").orElseThrow().promptBody().strip());

            Files.writeString(projectSkill.resolve("SKILL.md"), """
                    ---
                    name: demo
                    description: project
                    ---
                    refreshed body
                    """);
            assertEquals("refreshed body", catalog.getFull("demo").orElseThrow().promptBody().strip());
        } finally {
            System.setProperty("user.home", previousHome);
        }
    }

    @Test
    void ignoresBadYamlAndBuildsActiveContextOnlyForKnownSkills() throws Exception {
        writeSkill("broken", """
                ---
                invalid: [yaml
                ---
                fallback body
                """);
        writeSkill("valid", """
                ---
                name: valid
                ---
                valid body
                """);
        SkillCatalog catalog = new SkillCatalog();

        catalog.loadFromDirectory(temporaryDirectory.resolve("skills"));

        assertEquals(2, catalog.list().size());
        String context = catalog.buildActiveContext(new LinkedHashSet<>(java.util.List.of("missing", "valid")));
        assertTrue(context.contains("## Active Skills"));
        assertTrue(context.contains("### valid"));
        assertTrue(context.contains("valid body"));
        assertFalse(context.contains("missing"));
        assertEquals("", catalog.buildActiveContext(java.util.Set.of()));
    }

    private Path writeSkill(String name, String content) throws Exception {
        return writeSkill(temporaryDirectory.resolve("skills"), name, content);
    }

    private static Path writeSkill(Path root, String name, String content) throws Exception {
        Path directory = root.resolve(name);
        Files.createDirectories(directory);
        Files.writeString(directory.resolve("SKILL.md"), content);
        return directory;
    }
}
