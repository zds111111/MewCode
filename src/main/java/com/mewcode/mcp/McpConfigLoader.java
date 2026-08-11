package com.mewcode.mcp;

import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** MCP 两层配置的加载、合并、变量展开与无害降级逻辑。 */
public final class McpConfigLoader {
    private static final Pattern VARIABLE = Pattern.compile("\\$\\{([A-Za-z_][A-Za-z0-9_]*)}");

    private McpConfigLoader() {
    }

    public static McpConfig loadConfig(Path root) {
        Path userPath = Path.of(System.getProperty("user.home"), ".mewcode", "config.yaml");
        return loadConfig(root, userPath, System::getenv);
    }

    static McpConfig loadConfig(Path root, Path userPath, Function<String, String> environment) {
        Path projectPath = root.toAbsolutePath().normalize().resolve(".mewcode.yaml");
        Map<String, RawServer> user = loadFile(userPath);
        Map<String, RawServer> project = loadFile(projectPath);
        Map<String, RawServer> merged = new LinkedHashMap<>(user);
        merged.putAll(project);

        Set<String> warnedVariables = new LinkedHashSet<>();
        Map<String, ServerConfig> servers = new LinkedHashMap<>();
        for (Map.Entry<String, RawServer> entry : merged.entrySet()) {
            String name = entry.getKey();
            RawServer raw = entry.getValue();
            if (raw.error() != null) {
                warn("跳过 server %s：%s".formatted(name, raw.error()));
                continue;
            }
            RawServer expanded = expand(name, raw, environment, warnedVariables);
            validate(name, expanded).ifPresent(config -> servers.put(name, config));
        }
        return new McpConfig(servers);
    }

    private static Map<String, RawServer> loadFile(Path path) {
        if (path == null || !Files.isRegularFile(path)) {
            return Map.of();
        }
        try (Reader reader = Files.newBufferedReader(path)) {
            Object document = new Yaml(new SafeConstructor(new LoaderOptions())).load(reader);
            if (!(document instanceof Map<?, ?> root)) {
                warn("跳过配置文件 %s：根节点必须是映射对象".formatted(path));
                return Map.of();
            }
            Object value = root.get("mcp_servers");
            if (value == null) {
                return Map.of();
            }
            if (!(value instanceof Map<?, ?> serverMap)) {
                warn("跳过配置文件 %s：mcp_servers 必须是映射对象".formatted(path));
                return Map.of();
            }

            Map<String, RawServer> servers = new LinkedHashMap<>();
            for (Map.Entry<?, ?> entry : serverMap.entrySet()) {
                if (!(entry.getKey() instanceof String name) || name.isBlank()) {
                    warn("跳过配置文件 %s：server 名必须是非空字符串".formatted(path));
                    continue;
                }
                servers.put(name, parseServer(entry.getValue()));
            }
            return servers;
        } catch (Exception exception) {
            warn("跳过配置文件 %s：%s".formatted(path, safeMessage(exception)));
            return Map.of();
        }
    }

    private static RawServer parseServer(Object value) {
        if (!(value instanceof Map<?, ?> map)) {
            return RawServer.invalid("配置必须是映射对象");
        }
        try {
            return new RawServer(
                    optionalString(map, "type"),
                    optionalString(map, "command"),
                    stringList(map, "args"),
                    stringMap(map, "env"),
                    optionalString(map, "url"),
                    stringMap(map, "headers"),
                    null);
        } catch (IllegalArgumentException exception) {
            return RawServer.invalid(exception.getMessage());
        }
    }

    private static Optional<ServerConfig> validate(String name, RawServer server) {
        if (server.type() == null) {
            warn("跳过 server %s：type 必须是 stdio 或 http".formatted(name));
            return Optional.empty();
        }
        TransportType type = switch (server.type()) {
            case "stdio" -> TransportType.STDIO;
            case "http" -> TransportType.HTTP;
            default -> {
                warn("跳过 server %s：type 必须是 stdio 或 http".formatted(name));
                yield null;
            }
        };
        if (type == null) {
            return Optional.empty();
        }
        if (type == TransportType.STDIO && isBlank(server.command())) {
            warn("跳过 server %s：stdio 类型缺少 command".formatted(name));
            return Optional.empty();
        }
        if (type == TransportType.HTTP && isBlank(server.url())) {
            warn("跳过 server %s：http 类型缺少 url".formatted(name));
            return Optional.empty();
        }
        return Optional.of(new ServerConfig(
                type,
                server.command(),
                server.args(),
                server.env(),
                server.url(),
                server.headers()));
    }

    private static RawServer expand(
            String serverName,
            RawServer raw,
            Function<String, String> environment,
            Set<String> warnedVariables) {
        return new RawServer(
                raw.type(),
                raw.command(),
                raw.args(),
                expandMap(serverName, raw.env(), environment, warnedVariables),
                raw.url(),
                expandMap(serverName, raw.headers(), environment, warnedVariables),
                raw.error());
    }

    private static Map<String, String> expandMap(
            String serverName,
            Map<String, String> values,
            Function<String, String> environment,
            Set<String> warnedVariables) {
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<String, String> entry : values.entrySet()) {
            Matcher matcher = VARIABLE.matcher(entry.getValue());
            StringBuffer buffer = new StringBuffer();
            while (matcher.find()) {
                String variable = matcher.group(1);
                String replacement = environment.apply(variable);
                if (replacement == null) {
                    replacement = "";
                    if (warnedVariables.add(serverName + "\u0000" + variable)) {
                        warn("server %s 引用了未定义环境变量 ${%s}".formatted(serverName, variable));
                    }
                }
                matcher.appendReplacement(buffer, Matcher.quoteReplacement(replacement));
            }
            matcher.appendTail(buffer);
            result.put(entry.getKey(), buffer.toString());
        }
        return result;
    }

    private static String optionalString(Map<?, ?> values, String key) {
        Object value = values.get(key);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String text)) {
            throw new IllegalArgumentException(key + " 必须是字符串");
        }
        return text;
    }

    private static List<String> stringList(Map<?, ?> values, String key) {
        Object value = values.get(key);
        if (value == null) {
            return List.of();
        }
        if (!(value instanceof List<?> list)) {
            throw new IllegalArgumentException(key + " 必须是字符串列表");
        }
        List<String> result = new ArrayList<>();
        for (Object item : list) {
            if (!(item instanceof String text)) {
                throw new IllegalArgumentException(key + " 必须是字符串列表");
            }
            result.add(text);
        }
        return result;
    }

    private static Map<String, String> stringMap(Map<?, ?> values, String key) {
        Object value = values.get(key);
        if (value == null) {
            return Map.of();
        }
        if (!(value instanceof Map<?, ?> map)) {
            throw new IllegalArgumentException(key + " 必须是字符串映射");
        }
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (!(entry.getKey() instanceof String name) || !(entry.getValue() instanceof String text)) {
                throw new IllegalArgumentException(key + " 必须是字符串映射");
            }
            result.put(name, text);
        }
        return result;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static void warn(String message) {
        System.err.println("[mcp] warn: " + message);
    }

    private static String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null || message.isBlank() ? "无法解析 YAML" : message.lines().findFirst().orElse("无法解析 YAML");
    }

    private record RawServer(
            String type,
            String command,
            List<String> args,
            Map<String, String> env,
            String url,
            Map<String, String> headers,
            String error) {
        private RawServer {
            args = List.copyOf(args == null ? List.of() : args);
            env = Map.copyOf(env == null ? Map.of() : env);
            headers = Map.copyOf(headers == null ? Map.of() : headers);
        }

        static RawServer invalid(String error) {
            return new RawServer(null, null, List.of(), Map.of(), null, Map.of(), error);
        }
    }
}
