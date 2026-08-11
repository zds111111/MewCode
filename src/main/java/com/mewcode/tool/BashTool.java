package com.mewcode.tool;

import com.fasterxml.jackson.databind.JsonNode;

import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

final class BashTool implements Tool {
    private final Duration timeout;
    private final java.nio.file.Path workingDirectory;

    BashTool(Duration timeout, java.nio.file.Path workingDirectory) {
        this.timeout = timeout;
        this.workingDirectory = workingDirectory;
    }

    @Override
    public String name() {
        return "bash";
    }

    @Override
    public String description() {
        return isWindows()
                ? "在当前 Windows 工作目录执行 cmd.exe 命令，并返回输出与退出码。"
                        + "优先使用 dir、type、where；复杂命令可用 powershell -NoProfile -Command。"
                        + "只有没有合适专用工具时才使用此工具。"
                : "在当前工作目录执行 sh 命令，并返回输出与退出码。只有没有合适专用工具时才使用此工具。";
    }

    @Override
    public Map<String, Object> schema() {
        Map<String, String> fields = new LinkedHashMap<>();
        fields.put("command", "要执行的 shell 命令");
        return ToolSupport.objectSchema(fields, List.of("command"));
    }

    @Override
    public boolean readOnly() {
        return false;
    }

    @Override
    public ToolExecutionResult execute(JsonNode arguments) {
        Process process = null;
        Thread reader = null;
        try {
            String command = ToolSupport.requiredText(arguments, "command");
            ProcessBuilder builder = isWindows()
                    ? new ProcessBuilder("cmd", "/D", "/S", "/C", command)
                    : new ProcessBuilder("sh", "-c", command);
            builder.directory(ToolContext.current().cwd().orElse(workingDirectory).toFile());
            builder.redirectErrorStream(true);
            process = builder.start();
            CappedOutput output = new CappedOutput();
            Process runningProcess = process;
            reader = Thread.ofVirtual().start(() -> readOutput(runningProcess.getInputStream(), output));
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                reader.join();
                return ToolExecutionResult.error("命令超时（%d 秒）".formatted(timeout.toSeconds()));
            }
            reader.join();
            int exitCode = process.exitValue();
            String result = "exit_code: %d%n%s".formatted(
                    exitCode, output.text());
            if (output.truncated()) {
                result += "\n[truncated]";
            }
            return exitCode == 0
                    ? ToolExecutionResult.ok(result)
                    : ToolExecutionResult.error(result);
        } catch (IllegalArgumentException exception) {
            return ToolExecutionResult.error(exception.getMessage());
        } catch (InterruptedException exception) {
            if (process != null) {
                process.destroyForcibly();
            }
            if (reader != null) {
                reader.interrupt();
            }
            Thread.currentThread().interrupt();
            return ToolExecutionResult.error("命令执行被中断");
        } catch (IOException exception) {
            return ToolExecutionResult.error("命令执行失败：" + safeMessage(exception));
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static String safeMessage(Exception exception) {
        return exception.getMessage() == null ? "I/O 错误" : exception.getMessage();
    }

    private static void readOutput(InputStream input, CappedOutput output) {
        try (input) {
            byte[] buffer = new byte[4096];
            int read;
            while ((read = input.read(buffer)) >= 0) {
                output.append(buffer, read);
            }
        } catch (IOException ignored) {
            // 进程终止时输入流可能同时关闭，不影响已收集输出。
        }
    }

    private static final class CappedOutput {
        private static final int MAX_BYTES = 30_000;
        private final java.io.ByteArrayOutputStream bytes = new java.io.ByteArrayOutputStream();
        private boolean truncated;

        void append(byte[] buffer, int length) {
            int remaining = MAX_BYTES - bytes.size();
            if (remaining <= 0) {
                truncated = true;
                return;
            }
            int accepted = Math.min(remaining, length);
            bytes.write(buffer, 0, accepted);
            if (accepted < length) {
                truncated = true;
            }
        }

        String text() {
            byte[] output = bytes.toByteArray();
            if (!isWindows()) {
                return new String(output, StandardCharsets.UTF_8);
            }
            try {
                CharBuffer decoded = StandardCharsets.UTF_8.newDecoder()
                        .onMalformedInput(CodingErrorAction.REPORT)
                        .onUnmappableCharacter(CodingErrorAction.REPORT)
                        .decode(ByteBuffer.wrap(output));
                return decoded.toString();
            } catch (java.nio.charset.CharacterCodingException ignored) {
                return new String(output, Charset.forName("GBK"));
            }
        }

        boolean truncated() {
            return truncated;
        }
    }
}
