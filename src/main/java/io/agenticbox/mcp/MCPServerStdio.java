package io.agenticbox.mcp;

import io.modelcontextprotocol.client.McpClient;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.client.transport.ServerParameters;
import io.modelcontextprotocol.client.transport.StdioClientTransport;
import io.modelcontextprotocol.json.McpJsonMapper;
import java.util.List;
import java.util.Map;

/**
 * MCP server wrapper that runs a child process and speaks JSON-RPC over
 * stdio. Each {@link #connect()} spawns a fresh subprocess, which makes
 * reconnection via {@link MCPServers} safe.
 */
public final class MCPServerStdio extends AbstractMCPServer {
    private final String command;
    private final List<String> args;
    private final Map<String, String> env;

    public MCPServerStdio(String command, List<String> args, Map<String, String> env, MCPServerOptions options) {
        super(options.name() != null ? options.name() : "stdio: " + command, options);
        this.command = command;
        this.args = args == null ? List.of() : List.copyOf(args);
        this.env = env;
    }

    public MCPServerStdio(String command, List<String> args, MCPServerOptions options) {
        this(command, args, null, options);
    }

    public String command() {
        return command;
    }

    public List<String> args() {
        return args;
    }

    public Map<String, String> env() {
        return env;
    }

    @Override
    protected McpSyncClient buildClient() {
        ServerParameters.Builder params = ServerParameters.builder(command);
        if (!args.isEmpty()) {
            params.args(args);
        }
        if (env != null && !env.isEmpty()) {
            params.env(env);
        }
        StdioClientTransport transport = new StdioClientTransport(params.build(), McpJsonMapper.getDefault());
        return McpClient.sync(transport).requestTimeout(requestTimeout()).build();
    }
}
