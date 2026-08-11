package com.mewcode.permission;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayDeque;
import java.util.Deque;

/** 文件工具的项目目录围栏。 */
final class Sandbox {
    private Sandbox() {
    }

    static Path resolveRoot(Path root) throws IOException {
        return root.toAbsolutePath().normalize().toRealPath();
    }

    static boolean sandboxOK(Path root, String target) {
        try {
            Path resolved = resolvePath(root, target);
            return resolved.equals(root) || resolved.startsWith(root);
        } catch (Exception ignored) {
            return false;
        }
    }

    static Path resolvePath(Path root, String target) throws IOException {
        Path candidate = target == null || target.isBlank()
                ? root
                : Path.of(target);
        Path absolute = candidate.isAbsolute()
                ? candidate.toAbsolutePath().normalize()
                : root.resolve(candidate).toAbsolutePath().normalize();
        return evalSymlinksOrAncestor(absolute);
    }

    /**
     * 先解析存在部分的软链接；新建路径则回退至最近存在祖先后再拼回其余段。
     */
    static Path evalSymlinksOrAncestor(Path absolute) throws IOException {
        if (java.nio.file.Files.exists(absolute)) {
            return absolute.toRealPath();
        }

        Deque<Path> suffix = new ArrayDeque<>();
        Path ancestor = absolute;
        while (ancestor != null && !java.nio.file.Files.exists(ancestor)) {
            Path name = ancestor.getFileName();
            if (name != null) {
                suffix.addFirst(name);
            }
            ancestor = ancestor.getParent();
        }
        if (ancestor == null) {
            throw new IOException("找不到路径的已存在祖先：" + absolute);
        }

        Path resolved = ancestor.toRealPath();
        for (Path segment : suffix) {
            resolved = resolved.resolve(segment);
        }
        return resolved.normalize();
    }
}
