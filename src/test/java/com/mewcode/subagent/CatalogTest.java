package com.mewcode.subagent;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CatalogTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void loadsBuiltinRolesAndProjectOverridesUser() throws Exception {
        String originalHome = System.getProperty("user.home");
        Path home = temporaryDirectory.resolve("home");
        Path root = temporaryDirectory.resolve("project");
        try {
            System.setProperty("user.home", home.toString());
            write(home.resolve(".mewcode").resolve("agents").resolve("custom.md"), "user");
            write(root.resolve(".mewcode").resolve("agents").resolve("custom.md"), "project");
            Catalog catalog = Catalog.load(root);

            assertTrue(catalog.resolve("Explore").isPresent());
            assertEquals(Source.PROJECT, catalog.resolve("custom").orElseThrow().source());
            assertEquals("project", catalog.resolve("custom").orElseThrow().description());
            assertTrue(catalog.forkDefinition().isFork());
        } finally {
            System.setProperty("user.home", originalHome);
        }
    }

    private static void write(Path file, String description) throws Exception {
        Files.createDirectories(file.getParent());
        Files.writeString(file, """
                ---
                name: custom
                description: %s
                ---
                body
                """.formatted(description));
    }
}
