package com.mewcode.command;

import com.mewcode.permission.Mode;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class WorktreeCommandTest {
    @Test
    void dispatchesCreateAndListArguments() throws Exception {
        RecordingAccessor accessor = new RecordingAccessor();
        RecordingUi ui = new RecordingUi("create team/alice", accessor);
        WorktreeCommand.handle(ui);
        assertEquals("team/alice", accessor.created);
        assertEquals("Worktree 已创建：/tmp/team+alice（分支 worktree-team+alice）", ui.lines.getFirst());

        ui.arguments = "list";
        WorktreeCommand.handle(ui);
        assertEquals("team/alice  /tmp/team+alice  worktree-team+alice  [manual]", ui.lines.getLast());
    }

    private static final class RecordingAccessor implements WorktreeAccessor {
        private String created;

        @Override
        public CreateResult create(String name) {
            created = name;
            return new CreateResult("/tmp/team+alice", "worktree-team+alice");
        }

        @Override
        public List<WorktreeSummary> list() {
            return List.of(new WorktreeSummary(
                    "team/alice", "/tmp/team+alice", "worktree-team+alice", false, true));
        }

        @Override public String enter(String name) { return "/tmp/" + name; }
        @Override public void exit(boolean remove, boolean discard) { }
        @Override public void remove(String name, boolean discard) { }
    }

    private static final class RecordingUi implements Ui {
        private final List<String> lines = new ArrayList<>();
        private String arguments;
        private final WorktreeAccessor accessor;

        private RecordingUi(String arguments, WorktreeAccessor accessor) {
            this.arguments = arguments;
            this.accessor = accessor;
        }

        @Override public void println(String text) { lines.add(text); }
        @Override public void error(String text) { lines.add(text); }
        @Override public Mode mode() { return Mode.DEFAULT; }
        @Override public void setMode(Mode mode) { }
        @Override public void sendPreset(String displayLabel, String userMessage) { }
        @Override public void quit() { }
        @Override public void forceCompact() { }
        @Override public void openResumeMenu() { }
        @Override public void clearAndNewSession() { }
        @Override public long inputTokens() { return 0; }
        @Override public long outputTokens() { return 0; }
        @Override public int toolCount() { return 0; }
        @Override public int memoryCount() { return 0; }
        @Override public List<String> memoryFileNames() { return List.of(); }
        @Override public String modelName() { return ""; }
        @Override public String workingDirectory() { return ""; }
        @Override public String sessionId() { return ""; }
        @Override public String sessionPath() { return ""; }
        @Override public String commandArguments() { return arguments; }
        @Override public WorktreeAccessor worktreeAccessor() { return accessor; }
    }
}
