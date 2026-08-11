package com.mewcode.hook;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 执行 shell、prompt、http 和 subagent 四类 Hook 动作。 */
public final class HookExecutor {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final Pattern TEMPLATE = Pattern.compile("\\$\\{([^}]+)}");

    private final HttpClient httpClient;

    public HookExecutor() {
        this(HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build());
    }

    HookExecutor(HttpClient httpClient) {
        this.httpClient = httpClient;
    }

    public ExecutionResult run(HookRule rule, Payload payload, boolean blocking) {
        return switch (rule.action()) {
            case Action.Shell shell -> runShell(shell, payload, blocking, rule.timeout());
            case Action.Prompt prompt -> new ExecutionResult(false, "", prompt.text(), null);
            case Action.Http http -> runHttp(http, payload, blocking, rule.timeout());
            case Action.Subagent subagent -> runSubagent(subagent);
        };
    }

    private static ExecutionResult runShell(
            Action.Shell action,
            Payload payload,
            boolean blocking,
            Duration timeout) {
        Process process = null;
        try {
            ProcessBuilder builder = isWindows()
                    ? new ProcessBuilder("cmd", "/D", "/S", "/C", action.command())
                    : new ProcessBuilder("sh", "-c", action.command());
            builder.redirectErrorStream(false);
            process = builder.start();
            Process running = process;
            ByteArrayOutputStream stdout = new ByteArrayOutputStream();
            ByteArrayOutputStream stderr = new ByteArrayOutputStream();
            Thread stdoutReader = Thread.ofVirtual().start(() -> copy(running.getInputStream(), stdout));
            Thread stderrReader = Thread.ofVirtual().start(() -> copy(running.getErrorStream(), stderr));
            try (OutputStreamWriter input = new OutputStreamWriter(process.getOutputStream(), StandardCharsets.UTF_8)) {
                input.write(payload.toSortedJson());
                input.write('\n');
            } catch (IOException ignored) {
                // 快速退出的脚本可能在读取 stdin 前关闭管道；仍需按其退出码判定。
            }
            if (!process.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                stdoutReader.join();
                stderrReader.join();
                return ExecutionResult.failed(new TimeoutException("shell hook timed out after " + timeout));
            }
            stdoutReader.join();
            stderrReader.join();
            String out = stdout.toString(StandardCharsets.UTF_8).stripTrailing();
            String err = stderr.toString(StandardCharsets.UTF_8).stripTrailing();
            int exit = process.exitValue();
            if (blocking && exit == 2) {
                String reason = err.isBlank() ? out : err;
                return new ExecutionResult(true, reason, null, null);
            }
            if (exit == 0) {
                return ExecutionResult.empty();
            }
            String message = err.isBlank() ? out : err;
            return ExecutionResult.failed(new IllegalStateException(
                    "shell exited " + exit + (message.isBlank() ? "" : ": " + message)));
        } catch (InterruptedException exception) {
            if (process != null) {
                process.destroyForcibly();
            }
            Thread.currentThread().interrupt();
            return ExecutionResult.failed(exception);
        } catch (Exception exception) {
            return ExecutionResult.failed(exception);
        }
    }

    private ExecutionResult runHttp(
            Action.Http action,
            Payload payload,
            boolean blocking,
            Duration timeout) {
        try {
            String body = action.bodyTemplate() == null
                    ? payload.toSortedJson()
                    : renderTemplate(action.bodyTemplate(), payload);
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(action.url()))
                    .timeout(timeout)
                    .method(action.method(), HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8));
            action.headers().forEach(request::header);
            if (!action.headers().containsKey("Content-Type")) {
                request.header("Content-Type", "application/json; charset=utf-8");
            }
            HttpResponse<String> response = httpClient.send(
                    request.build(),
                    HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() < 200 || response.statusCode() >= 300) {
                return ExecutionResult.failed(new IOException("HTTP status " + response.statusCode()));
            }
            if (!blocking || response.body().isBlank()) {
                return ExecutionResult.empty();
            }
            JsonNode decision = JSON.readTree(response.body());
            if (decision != null
                    && "block".equalsIgnoreCase(decision.path("decision").asText())
                    && decision.hasNonNull("reason")) {
                return new ExecutionResult(true, decision.get("reason").asText(), null, null);
            }
            return ExecutionResult.empty();
        } catch (Exception exception) {
            return ExecutionResult.failed(exception);
        }
    }

    private static ExecutionResult runSubagent(Action.Subagent action) {
        System.err.printf("[hook subagent] not yet implemented, skipped: %s%n", action.agentName());
        return ExecutionResult.empty();
    }

    static String renderTemplate(String template, Payload payload) {
        Matcher matcher = TEMPLATE.matcher(template);
        StringBuffer rendered = new StringBuffer();
        while (matcher.find()) {
            matcher.appendReplacement(rendered, Matcher.quoteReplacement(payload.getByPath(matcher.group(1).strip())));
        }
        matcher.appendTail(rendered);
        return rendered.toString();
    }

    private static void copy(java.io.InputStream stream, ByteArrayOutputStream target) {
        try (stream) {
            stream.transferTo(target);
        } catch (IOException ignored) {
            // 进程终止时流关闭属于正常情况。
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }
}
