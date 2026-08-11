package com.mewcode.subagent;

import java.io.IOException;
import java.io.InputStream;
import java.util.Comparator;
import java.util.List;

/** 从 classpath 读取随程序发布的内置子 Agent 定义。 */
public final class BuiltinLoader {
    private static final List<String> FILES = List.of("general-purpose.md", "explore.md", "plan.md");

    private BuiltinLoader() {
    }

    public static List<Definition> builtinDefinitions() {
        return FILES.stream().map(BuiltinLoader::load).sorted(Comparator.comparing(Definition::name)).toList();
    }

    private static Definition load(String name) {
        String resource = "/subagent/builtin/" + name;
        try (InputStream input = BuiltinLoader.class.getResourceAsStream(resource)) {
            if (input == null) {
                throw new IllegalStateException("builtin agent missing: " + name);
            }
            return Parser.parseDefinition(input.readAllBytes(), "classpath:" + resource, Source.BUILTIN);
        } catch (IOException | RuntimeException exception) {
            throw new IllegalStateException("无法加载内置子 Agent：" + name, exception);
        }
    }
}
