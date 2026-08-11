package com.mewcode.tool;

import com.mewcode.compact.state.SessionContext;
import com.mewcode.team.TeammateContext;

import java.nio.file.Path;
import java.util.Optional;

/** 工具执行的显式上下文，避免依赖 JVM 进程级 cwd。 */
public final class ToolContext {
    private static final ThreadLocal<ToolContext> CURRENT = new ThreadLocal<>();
    private final Path cwd;
    private final TeammateContext teammate;
    private final SessionContext session;

    private ToolContext(Path cwd, TeammateContext teammate, SessionContext session) {
        this.cwd = cwd;
        this.teammate = teammate;
        this.session = session;
    }

    public static ToolContext root() {
        return new ToolContext(null, null, null);
    }

    public ToolContext withCwd(Path directory) {
        return new ToolContext(directory == null ? null : directory.toAbsolutePath().normalize(), teammate, session);
    }

    public ToolContext withTeammate(TeammateContext value) {
        return new ToolContext(cwd, value, session);
    }

    public ToolContext withSession(SessionContext value) {
        return new ToolContext(cwd, teammate, value);
    }

    public Optional<Path> cwd() {
        return Optional.ofNullable(cwd);
    }

    public Optional<TeammateContext> teammate() {
        return Optional.ofNullable(teammate);
    }

    public Optional<SessionContext> session() {
        return Optional.ofNullable(session);
    }

    public Path resolvePath(String value) {
        Path base = cwd == null ? Path.of("").toAbsolutePath().normalize() : cwd;
        if (value == null || value.isBlank()) {
            return base;
        }
        Path path = Path.of(value);
        return path.isAbsolute() ? path.normalize() : base.resolve(path).normalize();
    }

    public static ToolContext current() {
        ToolContext context = CURRENT.get();
        return context == null ? root() : context;
    }

    static Scope activate(ToolContext context) {
        ToolContext previous = CURRENT.get();
        CURRENT.set(context == null ? root() : context);
        return () -> {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        };
    }

    interface Scope extends AutoCloseable {
        @Override
        void close();
    }
}
