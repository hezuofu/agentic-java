package io.agenticbox;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.error.UserError;
import io.agenticbox.mcp.CallToolResult;
import io.agenticbox.mcp.MCPServer;
import io.agenticbox.mcp.MCPTool;
import io.agenticbox.mcp.MCPToolApprovalPolicy;
import io.agenticbox.mcp.MCPToolCache;
import io.agenticbox.mcp.MCPToolFilter;
import io.agenticbox.mcp.MCPToolFilterContext;
import io.agenticbox.mcp.MCPToolErrorFunction;
import io.agenticbox.mcp.MCPToolCacheKeyGenerator;
import io.agenticbox.mcp.MCPToolNames;
import io.agenticbox.mcp.MCPServerException;
import io.agenticbox.utils.ToolNames;
import io.modelcontextprotocol.client.McpSyncClient;
import io.modelcontextprotocol.spec.McpSchema;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Adapts approved tool names from an application-owned MCP client or server
 * into {@link Agent.Tool} actions.
 *
 * <p>Two entry points are supported:
 * <ul>
 *   <li>{@link #discover(McpSyncClient, Set, String, Agent.ApprovalPolicy, Agent.Guardrail, Agent.Guardrail)}
 *       for a caller that already owns a {@link McpSyncClient}.</li>
 *   <li>{@link #discover(MCPServer, Set, String, Agent.ApprovalPolicy, Agent.Guardrail, Agent.Guardrail)}
 *       (and {@link #discoverAll}) for the {@code io.agenticbox.mcp} server
 *       wrappers, which add caching, static name filtering, resources, prompts,
 *       and lifecycle management through {@link io.agenticbox.mcp.MCPServers}.</li>
 * </ul>
 *
 * <p>The application owns connection and shutdown. MCP tools require approval
 * by default; supply a policy to change this.
 */
public final class McpTools {
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final TypeReference<Map<String, Object>> ARGUMENTS = new TypeReference<>() {};
    private static final Agent.ApprovalPolicy ALWAYS_APPROVE = (context, arguments) -> true;

    /** Context and naming controls shared by multi-server discovery. */
    public record DiscoveryOptions(Agent.Context runContext, Agent agent,
                                   boolean includeServerInToolNames,
                                   Set<String> reservedToolNames,
                                   MCPToolCacheKeyGenerator cacheKeyGenerator,
                                   MCPToolApprovalPolicy approvalPolicy,
                                   MCPToolErrorFunction errorFunction,
                                   boolean errorFunctionPresent) {
        public static final DiscoveryOptions DEFAULT =
                new DiscoveryOptions(null, null, false, Set.of(), null, null, null, false);

        public DiscoveryOptions {
            reservedToolNames = reservedToolNames == null ? Set.of() : Set.copyOf(reservedToolNames);
        }

        public DiscoveryOptions(Agent.Context runContext, Agent agent) {
            this(runContext, agent, false, Set.of(), null, null, null, false);
        }

        public DiscoveryOptions(Agent.Context runContext, Agent agent,
                                boolean includeServerInToolNames,
                                Set<String> reservedToolNames) {
            this(runContext, agent, includeServerInToolNames, reservedToolNames, null, null, null, false);
        }

        public DiscoveryOptions(Agent.Context runContext, Agent agent,
                                boolean includeServerInToolNames,
                                Set<String> reservedToolNames,
                                MCPToolCacheKeyGenerator cacheKeyGenerator) {
            this(runContext, agent, includeServerInToolNames, reservedToolNames,
                    cacheKeyGenerator, null, null, false);
        }
    }

    private record SelectedServer(MCPServer server, int serverIndex, List<MCPTool> tools) {}

    private McpTools() {}

    /**
     * Discover allowlisted tools from an already-initialized Java MCP SDK
     * client. The allowlist is a strict contract: every configured name must be
     * advertised, and an empty allowlist yields no tools.
     */
    public static List<Agent.Tool> discover(McpSyncClient client, Set<String> allowlist, String prefix,
                                             Agent.ApprovalPolicy approval, Agent.Guardrail inputGuard,
                                             Agent.Guardrail outputGuard) {
        Objects.requireNonNull(client);
        if (!client.isInitialized()) throw new IllegalArgumentException("Initialize the MCP client before discovery");
        Set<String> allowed = Set.copyOf(allowlist);
        if (allowed.isEmpty()) return List.of();
        Objects.requireNonNull(prefix);
        var tools = new ArrayList<Agent.Tool>();
        var seen = new HashSet<String>();
        var cursors = new HashSet<String>();
        String cursor = null;
        do {
            var page = cursor == null ? client.listTools() : client.listTools(cursor);
            for (var tool : page.tools()) {
                if (!allowed.contains(tool.name())) continue;
                if (!seen.add(tool.name())) throw new IllegalStateException("Duplicate MCP tool name");
                tools.add(adapt(client, ToolNames.toFunctionToolName(prefix + tool.name()), tool,
                        approval == null ? ALWAYS_APPROVE : approval, inputGuard, outputGuard));
            }
            cursor = page.nextCursor();
            if (cursor != null && (!cursors.add(cursor) || cursors.size() > 100)) {
                throw new IllegalStateException("Invalid MCP tool pagination");
            }
        } while (cursor != null);
        if (!seen.equals(allowed)) throw new IllegalStateException("Configured MCP tools were not advertised");
        return List.copyOf(tools);
    }

    /** Discover tools from a single {@link MCPServer}, applying its configured static filter. */
    public static List<Agent.Tool> discover(MCPServer server, Set<String> allowlist, String prefix,
                                             Agent.ApprovalPolicy approval, Agent.Guardrail inputGuard,
                                             Agent.Guardrail outputGuard) {
        return discover(server, allowlist, server.toolFilter(), prefix, approval, inputGuard, outputGuard);
    }

    /**
     * Discover tools from a single {@link MCPServer}. The static filter narrows
     * the advertised set; the allowlist, when non-null, is a strict contract
     * (every configured name must survive the filter, and an empty allowlist
     * yields no tools).
     */
    public static List<Agent.Tool> discover(MCPServer server, Set<String> allowlist, MCPToolFilter filter,
                                             String prefix, Agent.ApprovalPolicy approval,
                                             Agent.Guardrail inputGuard, Agent.Guardrail outputGuard) {
        return discover(server, allowlist, filter, prefix, approval, inputGuard, outputGuard,
                DiscoveryOptions.DEFAULT);
    }

    /** Discover from one server with optional callable-filter run context. */
    public static List<Agent.Tool> discover(MCPServer server, Set<String> allowlist, MCPToolFilter filter,
                                             String prefix, Agent.ApprovalPolicy approval,
                                             Agent.Guardrail inputGuard, Agent.Guardrail outputGuard,
                                             DiscoveryOptions options) {
        Objects.requireNonNull(server);
        if (!server.isInitialized()) throw new IllegalArgumentException("Initialize the MCP server before discovery");
        Objects.requireNonNull(prefix);
        DiscoveryOptions discovery = options == null ? DiscoveryOptions.DEFAULT : options;
        if (allowlist != null && allowlist.isEmpty()) return List.of();
        Set<String> allowed = allowlist == null ? null : Set.copyOf(allowlist);
        List<MCPTool> selected = selectTools(server, filter, allowed, discovery);
        if (allowed != null && !namesOf(selected).equals(allowed)) {
            throw new IllegalStateException("Configured MCP tools were not advertised");
        }
        var tools = new ArrayList<Agent.Tool>();
        for (MCPTool tool : selected) {
            String publicName = ToolNames.toFunctionToolName(prefix + tool.name());
            tools.add(adapt(server, publicName, tool, approval, inputGuard, outputGuard, discovery));
        }
        return List.copyOf(tools);
    }

    /** Discover tools from several servers, detecting duplicate public tool names across servers. */
    public static List<Agent.Tool> discoverAll(List<MCPServer> servers, Set<String> allowlist, String prefix,
                                                Agent.ApprovalPolicy approval, Agent.Guardrail inputGuard,
                                                Agent.Guardrail outputGuard) {
        return discoverAll(servers, allowlist, null, prefix, approval, inputGuard, outputGuard);
    }

    /**
     * Discover tools from several servers. Each server applies its own static
     * filter (or the supplied one); a non-null allowlist narrows across all
     * servers and must be fully advertised by at least one server. Duplicate
     * public tool names across servers raise a {@link UserError}.
     */
    public static List<Agent.Tool> discoverAll(List<MCPServer> servers, Set<String> allowlist,
                                                MCPToolFilter filter, String prefix,
                                                Agent.ApprovalPolicy approval, Agent.Guardrail inputGuard,
                                                Agent.Guardrail outputGuard) {
        return discoverAll(servers, allowlist, filter, prefix, approval, inputGuard, outputGuard,
                DiscoveryOptions.DEFAULT);
    }

    /** Discover from several servers with run-context filtering and optional qualified names. */
    public static List<Agent.Tool> discoverAll(List<MCPServer> servers, Set<String> allowlist,
                                                MCPToolFilter filter, String prefix,
                                                Agent.ApprovalPolicy approval, Agent.Guardrail inputGuard,
                                                Agent.Guardrail outputGuard, DiscoveryOptions options) {
        Objects.requireNonNull(servers);
        Objects.requireNonNull(prefix);
        DiscoveryOptions discovery = options == null ? DiscoveryOptions.DEFAULT : options;
        if (allowlist != null && allowlist.isEmpty()) return List.of();
        Set<String> allowed = allowlist == null ? null : Set.copyOf(allowlist);
        var batches = new ArrayList<SelectedServer>();
        var found = new HashSet<String>();
        for (int serverIndex = 0; serverIndex < servers.size(); serverIndex++) {
            MCPServer server = servers.get(serverIndex);
            List<MCPTool> selected = selectTools(server, filter, allowed, discovery);
            for (MCPTool tool : selected) found.add(tool.name());
            batches.add(new SelectedServer(server, serverIndex, selected));
        }
        if (allowed != null && !found.equals(allowed)) {
            throw new IllegalStateException("Configured MCP tools were not advertised");
        }

        Map<MCPToolNames.ToolKey, String> nameOverrides = Map.of();
        if (discovery.includeServerInToolNames()) {
            var namingBatches = batches.stream()
                    .map(batch -> new MCPToolNames.ToolBatch(batch.server().name(), batch.serverIndex(),
                            batch.tools().stream().map(MCPTool::name).toList()))
                    .toList();
            nameOverrides = MCPToolNames.assignPrefixedNames(namingBatches, discovery.reservedToolNames());
        }

        var all = new ArrayList<Agent.Tool>();
        var publicNames = new HashSet<String>();
        for (SelectedServer batch : batches) {
            for (int toolIndex = 0; toolIndex < batch.tools().size(); toolIndex++) {
                MCPTool tool = batch.tools().get(toolIndex);
                String publicName = discovery.includeServerInToolNames()
                        ? nameOverrides.get(new MCPToolNames.ToolKey(batch.serverIndex(), toolIndex))
                        : ToolNames.toFunctionToolName(prefix + tool.name());
                Agent.Tool adapted = adapt(batch.server(), publicName, tool,
                        approval, inputGuard, outputGuard, discovery);
                if (!publicNames.add(adapted.spec().name())) {
                    throw new UserError("Duplicate tool names found across MCP servers: " + adapted.spec().name());
                }
                all.add(adapted);
            }
        }
        return List.copyOf(all);
    }

    private static List<MCPTool> selectTools(MCPServer server, MCPToolFilter filter, Set<String> allowed,
                                             DiscoveryOptions discovery) {
        if (!server.isInitialized()) throw new IllegalArgumentException("Initialize the MCP server before discovery");
        List<MCPTool> fetched = listToolsFromServer(server, discovery);
        MCPToolFilter configured = filter == null ? server.toolFilter() : filter;
        var selected = new ArrayList<MCPTool>();
        var seen = new HashSet<String>();
        for (MCPTool tool : fetched) {
            if (!passesFilter(tool, configured, server, discovery)) continue;
            if (allowed != null && !allowed.contains(tool.name())) continue;
            if (!seen.add(tool.name())) throw new IllegalStateException("Duplicate MCP tool name");
            selected.add(tool);
        }
        return List.copyOf(selected);
    }

    private static List<MCPTool> listToolsFromServer(MCPServer server, DiscoveryOptions discovery) {
        // Approval policies must evaluate the current advertised definitions and
        // receive consistent per-call approval bindings, so skip the shared cache.
        if (!server.cacheToolsList() || discovery.approvalPolicy() != null) return server.listTools();
        var keyContext = new io.agenticbox.mcp.MCPToolCacheKeyContext(
                server, discovery.runContext(), discovery.agent());
        String cacheKey;
        try {
            cacheKey = discovery.cacheKeyGenerator() == null
                    ? MCPToolCacheKeyGenerator.defaultKey(keyContext)
                    : discovery.cacheKeyGenerator().generate(keyContext);
        } catch (RuntimeException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new MCPServerException(
                    "MCP tool cache-key generator failed for server '" + io.agenticbox.mcp.McpLogging.getMcpServerExternalName(server.name()) + "'", failure);
        }
        if (cacheKey == null || cacheKey.isEmpty()) {
            throw new UserError("MCP tool cache key must be a non-empty string");
        }
        List<MCPTool> cached = MCPToolCache.get(cacheKey);
        if (cached != null) return cached;
        List<MCPTool> tools = server.listTools();
        MCPToolCache.storeForServer(server.name(), cacheKey, tools);
        return tools;
    }

    private static boolean passesFilter(MCPTool tool, MCPToolFilter filter, MCPServer server,
                                        DiscoveryOptions discovery) {
        if (filter == null) return true;
        if (filter.callable() != null) {
            // TypeScript deliberately retains callable-filter tools when either
            // the run context or agent is unavailable.
            if (discovery.runContext() == null || discovery.agent() == null) return true;
            try {
                var context = new MCPToolFilterContext(discovery.runContext(), discovery.agent(), server.name());
                return filter.callable().filter(context, tool);
            } catch (RuntimeException failure) {
                throw failure;
            } catch (Exception failure) {
                throw new MCPServerException("MCP tool filter failed for server '"
                        + io.agenticbox.mcp.McpLogging.getMcpServerExternalName(server.name())
                        + "', tool '" + tool.name() + "'", failure);
            }
        }
        List<String> allowed = filter.allowedToolNames();
        List<String> blocked = filter.blockedToolNames();
        boolean allow = allowed.isEmpty() || allowed.contains(tool.name());
        boolean block = blocked.contains(tool.name());
        return allow && !block;
    }

    private static Set<String> namesOf(List<MCPTool> tools) {
        var names = new HashSet<String>();
        for (MCPTool tool : tools) {
            names.add(tool.name());
        }
        return names;
    }

    private static Agent.Tool adapt(McpSyncClient client, String publicName, McpSchema.Tool tool,
                                    Agent.ApprovalPolicy approval, Agent.Guardrail inputGuard,
                                    Agent.Guardrail outputGuard) {
        var input = Agent.json(tool.inputSchema());
        if (!input.isObject() || !input.path("type").asText().equals("object")) {
            throw new IllegalArgumentException("MCP tool requires an object input schema");
        }
        var declaredOutput = Agent.json(tool.outputSchema());
        Schemas.compile(declaredOutput);
        var spec = Model.ToolSpec.builder(publicName, Objects.toString(tool.description(), ""), input)
                .strict(isStrictSchema(input))
                .providerData(Agent.json(tool))
                .mcpAnnotations(tool.annotations() == null ? null : Agent.json(tool.annotations()))
                .build();
        return new Agent.Tool(spec, (context, arguments) -> {
            context.cancellation().check();
            var response = client.callTool(
                    new McpSchema.CallToolRequest(tool.name(), JSON.convertValue(arguments, ARGUMENTS)));
            boolean isError = Boolean.TRUE.equals(response.isError());
            JsonNode structured = Agent.json(response.structuredContent());
            if (!isError && !structured.isNull()) {
                Schemas.validate(declaredOutput, structured, "Invalid MCP structured output");
            }
            // The TypeScript SDK returns the single content block directly, or
            // the full content array for multiple blocks. MCP isError is data,
            // not a transport exception.
            return selectToolOutput(Agent.json(response.content()), structured, isError, false);
        }, approval == null ? ALWAYS_APPROVE : approval, inputGuard, outputGuard, null);
    }

    private static Agent.Tool adapt(MCPServer server, String publicName, MCPTool tool,
                                    Agent.ApprovalPolicy approval, Agent.Guardrail inputGuard,
                                    Agent.Guardrail outputGuard, DiscoveryOptions discovery) {
        JsonNode input = tool.inputSchema();
        if (!input.isObject() || !input.path("type").asText().equals("object")) {
            throw new IllegalArgumentException("MCP tool requires an object input schema");
        }
        JsonNode declaredOutput = tool.outputSchema();
        Schemas.compile(declaredOutput);
        JsonNode rawDefinition = rawTool(tool);
        var spec = Model.ToolSpec.builder(publicName, tool.description(), input)
                .strict(isStrictSchema(input))
                .providerData(rawDefinition)
                .mcpAnnotations(tool.annotations())
                .build();
        Agent.ApprovalPolicy effectiveApproval = approval == null ? ALWAYS_APPROVE : approval;
        if (discovery.approvalPolicy() != null) {
            var target = new MCPToolApprovalPolicy.Tool(tool.name(), tool.annotations(), server);
            effectiveApproval = (context, arguments) ->
                    discovery.approvalPolicy().required(context, target);
        }
        return new Agent.Tool(spec, (context, arguments) -> {
            context.cancellation().check();
            recordServerOnCurrentSpan(server.name());
            Map<String, Object> invocationArguments = JSON.convertValue(arguments, ARGUMENTS);
            Map<String, Object> meta = null;
            if (server.toolMetaResolver() != null) {
                meta = server.toolMetaResolver().resolve(new io.agenticbox.mcp.MCPToolMetaContext(
                        context, server.name(), tool.name(), invocationArguments));
            }
            context.cancellation().check();
            CallToolResult response = server.callTool(tool.name(), invocationArguments, meta);
            JsonNode structured = response.structuredContent();
            if (!response.isError() && structured != null && !structured.isNull()) {
                Schemas.validate(declaredOutput, structured, "Invalid MCP structured output");
            }
            return selectToolOutput(response.content(), structured, response.isError(),
                    server.useStructuredContent());
        }, effectiveApproval, inputGuard, outputGuard, null,
                serverToolOptions(server, discovery, rawDefinition));
    }

    /**
     * Stamps the enclosing function span with the server the MCP tool came from, mirroring
     * {@code mcp.ts} writing {@code spanData['mcp_data'] = { server }} while the call runs.
     * Written unconditionally: the server name is already the redacted external form, so it
     * carries no credentials and no tool arguments. Silent when no function span is open.
     */
    static void recordServerOnCurrentSpan(String serverName) {
        if (serverName == null) return;
        io.agenticbox.tracing.Span<?> span = io.agenticbox.tracing.TracingContext.getCurrentSpan();
        if (span == null
                || !(span.spanData() instanceof io.agenticbox.tracing.SpanData.FunctionSpanData function)) {
            return;
        }
        ObjectNode data = io.agenticbox.tracing.TracingJson.obj();
        data.put("server", MCPToolNames.externalServerName(serverName));
        function.mcp_data(data.toString());
    }

    private static Agent.ToolOptions serverToolOptions(
            MCPServer server, DiscoveryOptions discovery, JsonNode rawDefinition) {
        boolean serverConfigured = server.hasErrorFunction();
        MCPToolErrorFunction formatter = serverConfigured
                ? server.errorFunction()
                : discovery.errorFunctionPresent() ? discovery.errorFunction() : null;
        boolean explicitlyDisabled = (serverConfigured && formatter == null)
                || (!serverConfigured && discovery.errorFunctionPresent() && formatter == null);
        Agent.ErrorFunction errorFunction = formatter == null ? null : (context, arguments, failure) ->
                Agent.json(formatter.recover(new MCPToolErrorFunction.Args(context, failure)));
        String approvalBinding = discovery.approvalPolicy() == null
                ? null : approvalDefinitionHash(server, rawDefinition);
        return new Agent.ToolOptions(null, null, null, null, errorFunction, explicitlyDisabled,
                server.toolInputGuardrails(), server.toolOutputGuardrails(), approvalBinding);
    }

    private static String approvalDefinitionHash(MCPServer server, JsonNode rawDefinition) {
        try {
            var canonical = io.agenticbox.tool.invocation.ToolInvocationFingerprint.stableStringify(
                    JSON.createObjectNode()
                            .put("server", server.name())
                            .set("definition", rawDefinition));
            var digest = java.security.MessageDigest.getInstance("SHA-256")
                    .digest(canonical.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(digest);
        } catch (java.security.NoSuchAlgorithmException failure) {
            throw new IllegalStateException("SHA-256 is unavailable", failure);
        }
    }

    private static JsonNode selectToolOutput(JsonNode content, JsonNode structured,
                                             boolean isError, boolean useStructuredContent) {
        if (useStructuredContent && !isError && structured != null && !structured.isNull()) {
            return structured;
        }
        if (content == null || content.isNull()) return JSON.nullNode();
        if (content.isArray()) {
            if (content.size() == 1) return content.get(0);
            return content;
        }
        return content;
    }

    /**
     * Whether the input schema is strict-compatible: an object schema with
     * {@code additionalProperties: false}, or an empty schema (which the SDK
     * treats as closed). Mirrors the TypeScript strict-conversion decision.
     */
    private static boolean isStrictSchema(JsonNode input) {
        JsonNode additional = input.get("additionalProperties");
        if (additional != null && additional.isBoolean()) {
            return !additional.asBoolean();
        }
        return input.path("properties").size() == 0 && input.path("required").size() == 0;
    }

    /** Serialize the raw MCP tool definition for provider/approval visibility. */
    private static JsonNode rawTool(MCPTool tool) {
        ObjectNode node = JSON.createObjectNode();
        node.put("name", tool.name());
        if (tool.title() != null && !tool.title().isEmpty()) node.put("title", tool.title());
        if (tool.description() != null && !tool.description().isEmpty()) node.put("description", tool.description());
        node.set("inputSchema", tool.inputSchema());
        if (tool.outputSchema() != null && !tool.outputSchema().isNull()) {
            node.set("outputSchema", tool.outputSchema());
        }
        if (tool.annotations() != null) {
            node.set("annotations", tool.annotations());
        }
        return node;
    }
}
