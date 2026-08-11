package com.mewcode.hook;

import com.mewcode.permission.Matcher;
import com.mewcode.permission.MatcherCompileException;
import com.mewcode.permission.Matchers;
import com.mewcode.permission.NotMatcher;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** 加载项目级和用户级 hooks.yaml，并在单条规则失败时无害降级。 */
public final class HookLoader {
    private static final Duration DEFAULT_TIMEOUT = Duration.ofSeconds(30);

    private HookLoader() {
    }

    public static HookEngine load(Path projectRoot) {
        Path root = projectRoot.toAbsolutePath().normalize();
        Path user = Path.of(System.getProperty("user.home"), ".mewcode", "hooks.yaml");
        return load(root, user);
    }

    static HookEngine load(Path projectRoot, Path userPath) {
        List<HookRule> rules = new ArrayList<>();
        List<String> sources = new ArrayList<>();
        Set<String> names = new HashSet<>();
        loadFile(projectRoot.resolve(".mewcode").resolve("hooks.yaml"), rules, sources, names);
        loadFile(userPath, rules, sources, names);
        return new HookEngine(rules, sources, new HookExecutor());
    }

    private static void loadFile(Path file, List<HookRule> rules, List<String> sources, Set<String> names) {
        if (!Files.isRegularFile(file)) {
            return;
        }
        Object loaded;
        try (Reader reader = Files.newBufferedReader(file)) {
            loaded = new Yaml(new SafeConstructor(new LoaderOptions())).load(reader);
        } catch (Exception exception) {
            System.err.printf("hooks file \"%s\" parse failed: %s%n", file, message(exception));
            return;
        }
        if (!(loaded instanceof Map<?, ?> root) || !(root.get("hooks") instanceof List<?> hooks)) {
            System.err.printf("hooks file \"%s\" parse failed: top-level hooks must be a list%n", file);
            return;
        }
        sources.add(file.toAbsolutePath().normalize().toString());
        for (int index = 0; index < hooks.size(); index++) {
            Object raw = hooks.get(index);
            if (!(raw instanceof Map<?, ?> rawMap)) {
                System.err.printf("hook #%d in \"%s\": must be an object, skipped%n", index + 1, file);
                continue;
            }
            String label = text(rawMap.get("name"));
            try {
                HookRule rule = compileRule(rawMap, file);
                if (!names.add(rule.name())) {
                    System.err.printf("hook \"%s\": duplicate name, skipped%n", rule.name());
                    continue;
                }
                rules.add(rule);
            } catch (HookCompileException exception) {
                System.err.printf(
                        "hook \"%s\": %s, skipped%n",
                        label.isBlank() ? "#" + (index + 1) : label,
                        exception.getMessage());
            }
        }
    }

    private static HookRule compileRule(Map<?, ?> raw, Path source) throws HookCompileException {
        String name = requiredText(raw, "name");
        String eventText = requiredText(raw, "event");
        Event event = Event.parse(eventText)
                .orElseThrow(() -> new HookCompileException("unknown event \"" + eventText + "\""));
        Condition condition = compileCondition(raw.get("if"));
        Action action = compileAction(requiredMap(raw.get("action"), "action"));
        boolean onlyOnce = optionalBoolean(raw, "only_once");
        boolean async = optionalBoolean(raw, "async");
        if (async && event.isBlocking()) {
            throw new HookCompileException("async not allowed for blocking events");
        }
        return new HookRule(
                name,
                event,
                condition,
                action,
                onlyOnce,
                async,
                parseTimeout(raw.get("timeout")),
                source.toAbsolutePath().normalize().toString());
    }

    private static Condition compileCondition(Object value) throws HookCompileException {
        if (value == null) {
            return null;
        }
        Map<?, ?> condition = requiredMap(value, "if");
        boolean hasAll = condition.containsKey("all_of");
        boolean hasAny = condition.containsKey("any_of");
        if (hasAll == hasAny) {
            throw new HookCompileException("if must contain exactly one of all_of or any_of");
        }
        Object rawAtoms = condition.get(hasAll ? "all_of" : "any_of");
        if (!(rawAtoms instanceof List<?> atoms) || atoms.isEmpty()) {
            throw new HookCompileException("condition list must not be empty");
        }
        List<AtomCondition> compiled = new ArrayList<>();
        for (Object rawAtom : atoms) {
            Map<?, ?> atom = requiredMap(rawAtom, "condition item");
            compiled.add(new AtomCondition(requiredText(atom, "field"), compileMatcher(requiredMap(atom.get("match"), "match"))));
        }
        return new Condition(hasAll ? CombineMode.ALL_OF : CombineMode.ANY_OF, compiled);
    }

    private static Matcher compileMatcher(Map<?, ?> raw) throws HookCompileException {
        String type = requiredText(raw, "type").toLowerCase(Locale.ROOT);
        try {
            return switch (type) {
                case "exact" -> Matchers.compile("=" + requiredText(raw, "value"), false);
                case "glob" -> Matchers.compile(requiredText(raw, "value"), false);
                case "regex" -> Matchers.compile("~" + requiredText(raw, "value"), false);
                case "not" -> new NotMatcher(compileMatcher(requiredMap(raw.get("inner"), "inner")));
                default -> throw new HookCompileException("unknown match type \"" + type + "\"");
            };
        } catch (MatcherCompileException exception) {
            throw new HookCompileException(exception.getMessage(), exception);
        }
    }

    private static Action compileAction(Map<?, ?> raw) throws HookCompileException {
        String type = requiredText(raw, "type").toLowerCase(Locale.ROOT);
        return switch (type) {
            case "shell" -> new Action.Shell(requiredText(raw, "command"));
            case "prompt" -> new Action.Prompt(requiredText(raw, "text"));
            case "http" -> new Action.Http(
                    requiredText(raw, "url"),
                    text(raw.get("method")),
                    stringMap(raw.get("headers"), "headers"),
                    raw.get("body") == null ? null : requiredText(raw, "body"));
            case "subagent" -> new Action.Subagent(
                    requiredText(raw, "agent_name"),
                    requiredText(raw, "prompt"));
            default -> throw new HookCompileException("unknown action type \"" + type + "\"");
        };
    }

    private static Duration parseTimeout(Object value) throws HookCompileException {
        if (value == null) {
            return DEFAULT_TIMEOUT;
        }
        String text = text(value);
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile("^(\\d+)(ms|s|m)$")
                .matcher(text);
        if (!matcher.matches()) {
            throw new HookCompileException("timeout must use ms, s, or m units");
        }
        long amount;
        try {
            amount = Long.parseLong(matcher.group(1));
        } catch (NumberFormatException exception) {
            throw new HookCompileException("invalid timeout", exception);
        }
        Duration timeout = switch (matcher.group(2)) {
            case "ms" -> Duration.ofMillis(amount);
            case "s" -> Duration.ofSeconds(amount);
            case "m" -> Duration.ofMinutes(amount);
            default -> throw new IllegalStateException("unsupported duration unit");
        };
        if (timeout.isZero() || timeout.isNegative()) {
            throw new HookCompileException("timeout must be greater than zero");
        }
        return timeout;
    }

    private static Map<String, String> stringMap(Object value, String field) throws HookCompileException {
        if (value == null) {
            return Map.of();
        }
        Map<?, ?> raw = requiredMap(value, field);
        Map<String, String> values = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : raw.entrySet()) {
            if (!(entry.getKey() instanceof String key) || !(entry.getValue() instanceof String text)) {
                throw new HookCompileException(field + " must contain string keys and values");
            }
            values.put(key, text);
        }
        return values;
    }

    private static boolean optionalBoolean(Map<?, ?> values, String field) throws HookCompileException {
        Object value = values.get(field);
        if (value == null) {
            return false;
        }
        if (!(value instanceof Boolean bool)) {
            throw new HookCompileException(field + " must be boolean");
        }
        return bool;
    }

    private static Map<?, ?> requiredMap(Object value, String field) throws HookCompileException {
        if (!(value instanceof Map<?, ?> map)) {
            throw new HookCompileException(field + " must be an object");
        }
        return map;
    }

    private static String requiredText(Map<?, ?> values, String field) throws HookCompileException {
        String value = text(values.get(field));
        if (value.isBlank()) {
            throw new HookCompileException(field + " is required");
        }
        return value;
    }

    private static String text(Object value) {
        return value instanceof String string ? string.strip() : "";
    }

    private static String message(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? exception.getClass().getSimpleName() : message;
    }

    private static final class HookCompileException extends Exception {
        HookCompileException(String message) {
            super(message);
        }

        HookCompileException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
