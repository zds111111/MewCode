package com.mewcode.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.mewcode.skill.InstallReport;
import com.mewcode.skill.SkillCatalog;
import com.mewcode.skill.SkillInstaller;
import com.mewcode.skill.SkillSource;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * 将远程 GitHub Skill 安装到用户级目录的写入型工具。
 */
public final class InstallSkillTool implements Tool {
    private final SkillCatalog catalog;
    private final Path workspace;
    private final Runnable onInstalled;
    private final SkillInstaller installer;

    public InstallSkillTool(SkillCatalog catalog, Path workspace, Runnable onInstalled) {
        this(catalog, workspace, onInstalled, new SkillInstaller());
    }

    InstallSkillTool(SkillCatalog catalog, Path workspace, Runnable onInstalled, SkillInstaller installer) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.workspace = Objects.requireNonNull(workspace, "workspace");
        this.onInstalled = Objects.requireNonNull(onInstalled, "onInstalled");
        this.installer = Objects.requireNonNull(installer, "installer");
    }

    @Override
    public String name() {
        return "InstallSkill";
    }

    @Override
    public String description() {
        return "从 skills.sh 或 GitHub URL 安装 Skill 到用户级目录，安装后立即可用。";
    }

    @Override
    public Map<String, Object> schema() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("url", "skills.sh、github.com tree 或 raw.githubusercontent.com Skill URL");
        return ToolSupport.objectSchema(fields, List.of("url"));
    }

    @Override
    public boolean readOnly() {
        return false;
    }

    @Override
    public ToolExecutionResult execute(JsonNode arguments) {
        try {
            String url = ToolSupport.requiredText(arguments, "url");
            SkillSource source = installer.parseSkillURL(url);
            Path installRoot = Path.of(System.getProperty("user.home")).resolve(".mewcode").resolve("skills");
            InstallReport report = installer.install(source, installRoot);
            catalog.reload(workspace);
            onInstalled.run();
            return ToolExecutionResult.ok("已安装 Skill %s（%d 个文件，%d 字节）".formatted(
                    report.skillName(),
                    report.fileCount(),
                    report.totalBytes()));
        } catch (IllegalArgumentException | IOException exception) {
            String message = exception.getMessage();
            return ToolExecutionResult.error(message == null || message.isBlank() ? "安装 Skill 失败" : message);
        }
    }
}
