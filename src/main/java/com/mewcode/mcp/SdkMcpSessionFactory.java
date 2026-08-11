package com.mewcode.mcp;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.HttpClientStreamableHttpTransport;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.json.McpJsonMapper;
import io.modelcontextprotocol.json.jackson2.JacksonMcpJsonMapperSupplier;
import io.modelcontextprotocol.spec.McpClientTransport;
import io.modelcontextprotocol.spec.McpSchema;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 基于官方 MCP Java SDK 的 stdio 与 Streamable HTTP 会话工厂。 */
final class SdkMcpSessionFactory implements McpSessionFactory {
    private static final McpJsonMapper JSON = new JacksonMcpJsonMapperSupplier().get();

    private final Duration timeout;

    SdkMcpSessionFactory(Duration timeout) {
        this.timeout = timeout;
    }

    @Override
    public ConnectedServer connect(String name, ServerConfig config, String version) {
        McpClientTransport transport = switch (config.type()) {
            case STDIO -> stdioTransport(name, config);
            case HTTP -> httpTransport(config);
        };
        McpSyncClient client = McpClient.sync(transport)
                .requestTimeout(timeout)
                .initializationTimeout(timeout)
                .clientInfo(new McpSchema.Implementation("mewcode", version))
                .build();
        try {
            client.initialize();
            List<McpSchema.Tool> tools = client.listTools().tools();
            return new ConnectedServer(new SdkMcpSession(client), tools);
        } catch (RuntimeException exception) {
            client.close();
            throw exception;
        }
    }

    private static StdioClientTransport stdioTransport(String name, ServerConfig config) {
        Map<String, String> environment = new HashMap<>(System.getenv());
        environment.putAll(config.env());
        StdioClientTransport transport = new StdioClientTransport(
                ServerParameters.builder(config.command())
                        .args(config.args())
                        .env(environment)
                        .build(),
                JSON);
        transport.setStdErrorHandler(line -> System.err.println("[mcp] " + name + ": " + line));
        return transport;
    }

    private static HttpClientStreamableHttpTransport httpTransport(ServerConfig config) {
        return HttpClientStreamableHttpTransport.builder(config.url())
                .jsonMapper(JSON)
                .resumableStreams(false)
                .httpRequestCustomizer((builder, method, uri, body, context) ->
                        config.headers().forEach(builder::header))
                .build();
    }

    private record SdkMcpSession(McpSyncClient client) implements McpSession {
        @Override
        public McpSchema.CallToolResult callTool(String name, Map<String, Object> arguments) {
            return client.callTool(new McpSchema.CallToolRequest(name, arguments));
        }

        @Override
        public void close() {
            client.closeGracefully();
        }
    }
}
