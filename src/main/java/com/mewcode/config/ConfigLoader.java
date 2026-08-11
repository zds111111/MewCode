package com.mewcode.config;

import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.error.YAMLException;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class ConfigLoader {
    private static final Set<String> SUPPORTED_PROTOCOLS = Set.of("anthropic", "openai", "openai-compat");

    private ConfigLoader() {
    }

    public static AppConfig loadDefault() {
        return load(defaultRoot().resolve(".mewcode").resolve("config.yaml"));
    }

    public static Path defaultRoot() {
        Path workingDirectory = Path.of("").toAbsolutePath().normalize();
        Path root = findProjectRoot(workingDirectory);
        if (root != null) {
            return root;
        }

        String classPath = System.getProperty("java.class.path", "");
        String firstEntry = classPath.split(
                java.util.regex.Pattern.quote(java.io.File.pathSeparator), 2)[0];
        if (!firstEntry.isBlank()) {
            Path classPathEntry = Path.of(firstEntry).toAbsolutePath().normalize();
            Path start = Files.isDirectory(classPathEntry)
                    ? classPathEntry
                    : classPathEntry.getParent();
            root = findProjectRoot(start);
            if (root != null) {
                return root;
            }
        }
        return workingDirectory;
    }

    static Path findProjectRoot(Path start) {
        Path current = start;
        while (current != null) {
            if (Files.isRegularFile(current.resolve(".mewcode").resolve("config.yaml"))) {
                return current;
            }
            current = current.getParent();
        }
        return null;
    }

    public static AppConfig load(String path) {
        return load(Path.of(path));
    }

    public static AppConfig load(Path path) {
        if (!Files.isRegularFile(path)) {
            throw new ConfigException("配置文件不存在：" + path.toAbsolutePath());
        }

        try (Reader reader = Files.newBufferedReader(path)) {
            Object document = new Yaml().load(reader);
            if (!(document instanceof Map<?, ?> root)) {
                throw new ConfigException("配置文件根节点必须是映射对象");
            }
            return parse(root);
        } catch (IOException exception) {
            throw new ConfigException("无法读取配置文件：" + path.toAbsolutePath(), exception);
        } catch (YAMLException exception) {
            throw new ConfigException("YAML 格式错误：" + safeMessage(exception), exception);
        }
    }

    private static AppConfig parse(Map<?, ?> root) {
        Object providersValue = root.get("providers");
        if (!(providersValue instanceof List<?> rawProviders) || rawProviders.isEmpty()) {
            throw new ConfigException("providers 必须是至少包含一项的列表");
        }

        List<ProviderConfig> providers = new ArrayList<>();
        for (int index = 0; index < rawProviders.size(); index++) {
            Object rawProvider = rawProviders.get(index);
            if (!(rawProvider instanceof Map<?, ?> providerMap)) {
                throw new ConfigException("providers[" + index + "] 必须是映射对象");
            }
            providers.add(parseProvider(providerMap, index));
        }
        return new AppConfig(
                providers,
                optionalNullableBoolean(
                        root,
                        root.containsKey("enableSubAgentBackground")
                                ? "enableSubAgentBackground"
                                : "enable_subagent_background",
                        ""),
                parseFeatures(root.get("features")));
    }

    private static FeaturesConfig parseFeatures(Object rawFeatures) {
        if (rawFeatures == null) {
            return FeaturesConfig.defaults();
        }
        if (!(rawFeatures instanceof Map<?, ?> features)) {
            throw new ConfigException("features 必须是映射对象");
        }
        return new FeaturesConfig(
                optionalBoolean(
                        features,
                        features.containsKey("coordinatorMode") ? "coordinatorMode" : "coordinator_mode",
                        "features."),
                optionalBoolean(
                        features,
                        features.containsKey("forkTeammate") ? "forkTeammate" : "fork_teammate",
                        "features."));
    }

    private static ProviderConfig parseProvider(Map<?, ?> providerMap, int index) {
        String prefix = "providers[" + index + "].";
        String name = requiredString(providerMap, "name", prefix);
        String protocol = requiredString(providerMap, "protocol", prefix).toLowerCase();
        String apiKey = requiredString(providerMap, "api_key", prefix);
        String model = requiredString(providerMap, "model", prefix);
        String baseUrl = optionalString(providerMap, "base_url", prefix);
        boolean thinking = optionalBoolean(providerMap, "thinking", prefix);
        int contextWindow = optionalPositiveInteger(providerMap, "context_window", prefix);

        if (!SUPPORTED_PROTOCOLS.contains(protocol)) {
            throw new ConfigException(prefix + "protocol 必须是 anthropic、openai 或 openai-compat");
        }
        return new ProviderConfig(name, protocol, baseUrl, apiKey, model, thinking, contextWindow);
    }

    private static String requiredString(Map<?, ?> values, String key, String prefix) {
        String value = optionalString(values, key, prefix);
        if (value == null || value.isBlank()) {
            throw new ConfigException(prefix + key + " 不能为空");
        }
        return value;
    }

    private static String optionalString(Map<?, ?> values, String key, String prefix) {
        Object value = values.get(key);
        if (value == null) {
            return null;
        }
        if (!(value instanceof String string)) {
            throw new ConfigException(prefix + key + " 必须是字符串");
        }
        return string.trim();
    }

    private static boolean optionalBoolean(Map<?, ?> values, String key, String prefix) {
        Object value = values.get(key);
        if (value == null) {
            return false;
        }
        if (!(value instanceof Boolean bool)) {
            throw new ConfigException(prefix + key + " 必须是布尔值");
        }
        return bool;
    }

    private static Boolean optionalNullableBoolean(Map<?, ?> values, String key, String prefix) {
        if (!values.containsKey(key)) {
            return null;
        }
        Object value = values.get(key);
        if (!(value instanceof Boolean bool)) {
            throw new ConfigException(prefix + key + " 必须是布尔值");
        }
        return bool;
    }

    private static int optionalPositiveInteger(Map<?, ?> values, String key, String prefix) {
        Object value = values.get(key);
        if (value == null) {
            return 0;
        }
        if (!(value instanceof Number number) || number.longValue() != number.doubleValue()) {
            throw new ConfigException(prefix + key + " 必须是整数");
        }
        long parsed = number.longValue();
        if (parsed < 0 || parsed > Integer.MAX_VALUE) {
            throw new ConfigException(prefix + key + " 必须是非负整数");
        }
        return (int) parsed;
    }

    private static String safeMessage(Exception exception) {
        String message = exception.getMessage();
        return message == null ? "无法解析 YAML" : message.lines().findFirst().orElse("无法解析 YAML");
    }
}
