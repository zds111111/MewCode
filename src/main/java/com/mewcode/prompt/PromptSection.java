package com.mewcode.prompt;

import java.util.Objects;

/**
 * 系统提示中的一个有序模块。
 */
public record PromptSection(String name, int priority, String content, boolean optional) {
    public PromptSection {
        Objects.requireNonNull(name, "name");
        Objects.requireNonNull(content, "content");
        if (name.isBlank()) {
            throw new IllegalArgumentException("模块名称不能为空");
        }
        if (content.isBlank()) {
            throw new IllegalArgumentException("模块内容不能为空");
        }
    }
}
