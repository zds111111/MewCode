package com.mewcode.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.PrintWriter;
import java.util.Map;

/** 用于 stdio 集成测试的最小 MCP server。 */
public final class FixtureMcpServer {
    private static final ObjectMapper JSON = new ObjectMapper();

    private FixtureMcpServer() {
    }

    public static void main(String[] args) throws Exception {
        try (BufferedReader input = new BufferedReader(new InputStreamReader(System.in));
                PrintWriter output = new PrintWriter(System.out, true)) {
            String line;
            while ((line = input.readLine()) != null) {
                JsonNode request = JSON.readTree(line);
                if (request == null || !request.hasNonNull("method")) {
                    continue;
                }
                String method = request.get("method").asText();
                if (!request.has("id")) {
                    continue;
                }
                ObjectNode response = JSON.createObjectNode();
                response.put("jsonrpc", "2.0");
                response.set("id", request.get("id"));
                ObjectNode result = response.putObject("result");
                switch (method) {
                    case "initialize" -> {
                        result.put("protocolVersion", "2025-11-25");
                        result.putObject("capabilities").putObject("tools");
                        ObjectNode serverInfo = result.putObject("serverInfo");
                        serverInfo.put("name", "fixture");
                        serverInfo.put("version", "1.0");
                    }
                    case "tools/list" -> {
                        ObjectNode tool = result.putArray("tools").addObject();
                        tool.put("name", "echo");
                        tool.put("description", "返回输入和注入环境变量");
                        tool.putObject("inputSchema").put("type", "object");
                    }
                    case "tools/call" -> {
                        String token = System.getenv().getOrDefault("MCP_FIXTURE_TOKEN", "");
                        String message = request.path("params").path("arguments").path("message").asText();
                        result.putArray("content").addObject()
                                .put("type", "text")
                                .put("text", message + ":" + token);
                    }
                    default -> result.putArray("content");
                }
                output.println(JSON.writeValueAsString(response));
            }
        }
    }
}
