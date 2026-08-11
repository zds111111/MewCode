package com.mewcode.permission;

import com.mewcode.llm.ToolCall;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/** 黑名单、路径围栏、规则和模式兜底组成的前四层权限引擎。 */
public final class PermissionEngine {
    private final Path root;
    private final RuleSet user;
    private final RuleSet project;
    private final RuleSet local;
    private final Path localPath;
    private final Mode startMode;

    private PermissionEngine(
            Path root,
            Settings userSettings,
            Settings projectSettings,
            Settings localSettings,
            Path localPath) {
        this.root = root;
        this.user = Settings.toRuleSet(userSettings);
        this.project = Settings.toRuleSet(projectSettings);
        this.local = Settings.toRuleSet(localSettings);
        this.localPath = localPath;
        this.startMode = firstMode(localSettings, projectSettings, userSettings).orElse(Mode.DEFAULT);
    }

    public static PermissionEngine create(Path requestedRoot) {
        return create(requestedRoot, Path.of(System.getProperty("user.home"), ".mewcode", "settings.yaml"));
    }

    static PermissionEngine create(Path requestedRoot, Path userPath) {
        Path fallback = requestedRoot.toAbsolutePath().normalize();
        Path root = fallback;
        try {
            root = Sandbox.resolveRoot(requestedRoot);
        } catch (IOException exception) {
            System.err.println("权限引擎降级：无法解析项目根目录：" + exception.getMessage());
        }
        Path projectPath = root.resolve(".mewcode").resolve("settings.yaml");
        Path localPath = root.resolve(".mewcode").resolve("settings.local.yaml");
        return new PermissionEngine(
                root,
                Settings.load(userPath),
                Settings.load(projectPath),
                Settings.load(localPath),
                localPath);
    }

    public CheckResult check(Mode mode, ToolCall call, boolean readOnly) {
        Category category = Settings.categorize(call.name(), readOnly);
        String friendly = Settings.friendlyName(call.name());
        Settings.TargetInfo target = Settings.extractTarget(call);

        if ("bash".equals(call.name())
                && target.ok()
                && Blacklist.hitsBlacklist(target.target())) {
            return denied("命中危险命令黑名单：" + target.target());
        }

        String ruleTarget = target.target();
        if (target.file()) {
            if (!target.ok()) {
                return denied("无法解析文件路径参数，安全拒绝");
            }
            if (!Sandbox.sandboxOK(root, target.target())) {
                return denied("路径在项目目录之外：" + target.target());
            }
            try {
                ruleTarget = root.relativize(Sandbox.resolvePath(root, target.target()))
                        .toString()
                        .replace('\\', '/');
            } catch (IOException exception) {
                return denied("无法解析文件路径参数，安全拒绝");
            }
        } else if (!target.ok()) {
            ruleTarget = "";
        }

        for (RuleSet rules : List.of(local, project, user)) {
            Optional<Decision> matched = rules.match(friendly, ruleTarget);
            if (matched.isPresent()) {
                return matched.get() == Decision.ALLOW
                        ? allowed()
                        : denied("匹配 deny 规则：" + friendly + "(" + ruleTarget + ")");
            }
        }

        Decision fallback = modeFallback(mode == null ? Mode.DEFAULT : mode, category);
        return fallback == Decision.ALLOW
                ? allowed()
                : new CheckResult(
                        Decision.ASK,
                        (mode == null ? Mode.DEFAULT : mode).displayName()
                                + " 模式中 " + category + " 类操作需确认");
    }

    public void persistLocalAllow(ToolCall call) throws IOException {
        Optional<Rule> rule = Persister.ruleFor(call, root);
        if (rule.isEmpty()) {
            return;
        }
        String ruleText = Persister.text(rule.get());
        Settings current = Settings.load(localPath);
        List<String> allow = new ArrayList<>(current.allow());
        if (!allow.contains(ruleText)) {
            allow.add(ruleText);
        }

        Map<String, Object> permissions = new LinkedHashMap<>();
        permissions.put("allow", allow);
        permissions.put("deny", current.deny());
        Map<String, Object> rootMap = new LinkedHashMap<>();
        if (current.defaultMode() != null && !current.defaultMode().isBlank()) {
            rootMap.put("defaultMode", current.defaultMode());
        }
        rootMap.put("permissions", permissions);

        Files.createDirectories(localPath.getParent());
        DumperOptions options = new DumperOptions();
        options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
        Files.writeString(localPath, new Yaml(options).dump(rootMap));
        local.addAllow(rule.get());
    }

    public Mode startMode() {
        return startMode;
    }

    static Decision modeFallback(Mode mode, Category category) {
        if (category == Category.READ || mode == Mode.BYPASS) {
            return Decision.ALLOW;
        }
        if (mode == Mode.ACCEPT_EDITS && category == Category.WRITE) {
            return Decision.ALLOW;
        }
        return Decision.ASK;
    }

    private static Optional<Mode> firstMode(Settings... settings) {
        for (Settings setting : settings) {
            Optional<Mode> parsed = Mode.parse(setting.defaultMode());
            if (parsed.isPresent()) {
                return parsed;
            }
        }
        return Optional.empty();
    }

    private static CheckResult allowed() {
        return new CheckResult(Decision.ALLOW, "");
    }

    private static CheckResult denied(String reason) {
        return new CheckResult(Decision.DENY, reason);
    }

    public record CheckResult(Decision decision, String reason) {
    }
}
