package com.mewcode.tool;

import com.mewcode.compact.state.SessionContext;
import org.junit.jupiter.api.Test;

import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ToolContextTest {
    @Test
    void resolvesRelativePathsAndRegistryUsesContext() throws Exception {
        Path root = Files.createTempDirectory("mewcode-tool-context");
        Files.writeString(root.resolve("probe.txt"), "inside-worktree");
        ToolContext context = ToolContext.root().withCwd(root);
        ToolRegistry registry = ToolRegistry.createDefault();

        assertEquals(root.resolve("probe.txt").normalize(), context.resolvePath("probe.txt"));
        ToolExecutionResult result = registry.execute("read_file", "{\"path\":\"probe.txt\"}", context);

        assertTrue(result.content().contains("inside-worktree"));
        assertTrue(!result.isError());
    }

    @Test
    void preservesSessionWhenDerivingWorkingDirectoryAndTeammateContext() throws Exception {
        Path root = Files.createTempDirectory("mewcode-tool-context");
        SessionContext session = SessionContext.create(root);

        ToolContext context = ToolContext.root().withSession(session).withCwd(root);

        assertEquals(session, context.session().orElseThrow());
        assertEquals(root.toAbsolutePath().normalize(), context.cwd().orElseThrow());
    }
}
