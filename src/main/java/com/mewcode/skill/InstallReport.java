package com.mewcode.skill;

import java.nio.file.Path;

/**
 * 一次远程 Skill 安装的可展示结果。
 */
public record InstallReport(String skillName, Path installDirectory, int fileCount, long totalBytes) {
}
