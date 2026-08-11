package com.mewcode.command;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.function.Predicate;

/** 内置命令的注册、查询与展示索引。 */
public final class CommandRegistry {
    private final Map<String, Command> byName = new HashMap<>();
    private final List<Command> commands = new ArrayList<>();

    public void register(Command command) {
        List<String> names = new ArrayList<>();
        names.add(command.name());
        names.addAll(command.aliases());
        for (String name : names) {
            Command existing = byName.get(name);
            if (existing != null) {
                throw new IllegalStateException("命令名称或别名冲突：" + name);
            }
        }
        for (String name : names) {
            byName.put(name, command);
        }
        commands.add(command);
    }

    public Optional<Command> lookup(String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        return Optional.ofNullable(byName.get(name.strip().toLowerCase(Locale.ROOT)));
    }

    public boolean contains(String name) {
        return lookup(name).isPresent();
    }

    public void unregisterIf(Predicate<Command> predicate) {
        commands.removeIf(predicate);
        byName.clear();
        for (Command command : commands) {
            byName.put(command.name(), command);
            command.aliases().forEach(alias -> byName.put(alias, command));
        }
    }

    public List<Command> visible() {
        return commands.stream()
                .filter(command -> !command.hidden())
                .sorted(Comparator.comparing(Command::name))
                .toList();
    }

    public List<Command> prefixMatch(String slashPrefix) {
        if (slashPrefix == null || !slashPrefix.startsWith("/")) {
            return List.of();
        }
        String prefix = slashPrefix.substring(1).toLowerCase(Locale.ROOT);
        return visible().stream()
                .filter(command -> command.name().startsWith(prefix))
                .toList();
    }
}
