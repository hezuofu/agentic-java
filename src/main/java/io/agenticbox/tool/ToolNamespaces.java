package io.agenticbox.tool;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.agenticbox.Agent;
import io.agenticbox.Model;
import io.agenticbox.error.UserError;
import java.util.ArrayList;
import java.util.List;

/**
 * Function-tool namespaces, mirrored from {@code toolNamespace} in {@code tool.ts}
 * (Responses API only: group function tools under a shared namespace).
 *
 * <p>TypeScript hides the namespace on the tool object behind a symbol. The JVM port carries the
 * same metadata in {@link Model.ToolSpec#providerData()} (always JSON-copied), under the field names
 * the platform uses: {@code namespace} and {@code namespace_description}. Nothing reaches the model
 * request unless the adapter forwards provider data, which is the same gating the TS symbol has.
 */
public final class ToolNamespaces {

    public static final String NAMESPACE_FIELD = "namespace";
    public static final String DESCRIPTION_FIELD = "namespace_description";

    /** Namespace metadata plus the function tools to attach. */
    public record Options(String name, String description, List<Agent.Tool> tools) {
    }

    private ToolNamespaces() {
    }

    /**
     * Validates the options and returns shallow clones of the tools carrying namespace metadata.
     *
     * <p>The original tools are left untouched: the TS code clones before overriding, because a tool
     * can be listed in a namespace and standalone at the same time.
     */
    public static List<Agent.Tool> attach(Options options) {
        if (options == null) {
            throw new UserError("toolNamespace() requires a namespace config object.");
        }
        if (options.name() == null || options.name().trim().isEmpty()) {
            throw new UserError("toolNamespace() requires a non-empty namespace name.");
        }
        if (options.description() == null || options.description().trim().isEmpty()) {
            throw new UserError("toolNamespace() requires a non-empty description because the "
                + "Responses API requires namespace descriptions.");
        }
        if (options.tools() == null) {
            throw new UserError("toolNamespace() requires an array of function tools.");
        }
        for (Object tool : options.tools()) {
            if (!(tool instanceof Agent.Tool)) {
                throw new UserError("toolNamespace() only supports FunctionTool instances.");
            }
        }

        String namespaceName = toFunctionToolName(options.name().trim());
        for (Agent.Tool tool : options.tools()) {
            if (namespaceName.equals(tool.spec().name())) {
                throw new UserError("toolNamespace() does not allow a tool named \""
                    + namespaceName + "\" inside namespace \"" + namespaceName
                    + "\" because Responses self-namespaced calls would be ambiguous.");
            }
        }
        String description = options.description().trim();

        List<Agent.Tool> namespaced = new ArrayList<>(options.tools().size());
        for (Agent.Tool tool : options.tools()) {
            namespaced.add(withNamespace(tool, namespaceName, description));
        }
        return List.copyOf(namespaced);
    }

    /** Returns the namespace a tool belongs to, or {@code null} when it has none. */
    public static String namespaceOf(Agent.Tool tool) {
        JsonNode providerData = providerData(tool);
        JsonNode namespace = providerData == null ? null : providerData.get(NAMESPACE_FIELD);
        return namespace != null && namespace.isTextual() && !namespace.asText().isEmpty()
            ? namespace.asText()
            : null;
    }

    /** Returns the namespace description, or {@code null} when the tool has none. */
    public static String descriptionOf(Agent.Tool tool) {
        JsonNode providerData = providerData(tool);
        JsonNode description = providerData == null ? null : providerData.get(DESCRIPTION_FIELD);
        return description != null && description.isTextual() ? description.asText() : null;
    }

    /**
     * Normalizes a raw namespace/tool name the way {@code toFunctionToolName} does: whitespace and
     * non-alphanumerics become underscores; an all-separator name is rejected.
     */
    public static String toFunctionToolName(String name) {
        if (name == null) {
            throw new IllegalArgumentException("Tool name cannot be empty");
        }
        String normalized = name.replaceAll("\\s", "_").replaceAll("[^a-zA-Z0-9]", "_");
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("Tool name cannot be empty");
        }
        return normalized;
    }

    private static Agent.Tool withNamespace(Agent.Tool tool, String namespace, String description) {
        Model.ToolSpec spec = tool.spec();
        JsonNode existing = spec.providerData();
        ObjectNode providerData = existing != null && existing.isObject()
            ? ((ObjectNode) existing).deepCopy()
            : com.fasterxml.jackson.databind.node.JsonNodeFactory.instance.objectNode();
        providerData.put(NAMESPACE_FIELD, namespace);
        providerData.put(DESCRIPTION_FIELD, description);
        Model.ToolSpec namespaced = new Model.ToolSpec(spec.name(), spec.description(),
            spec.inputSchema(), spec.strict(), spec.deferLoading(), providerData,
            spec.allowedCallers(), spec.mcpAnnotations());
        return new Agent.Tool(namespaced, tool.handler(), tool.approval(), tool.inputGuard(),
            tool.outputGuard(), tool.outputSchema(), tool.options());
    }

    private static JsonNode providerData(Agent.Tool tool) {
        return tool == null ? null : tool.spec().providerData();
    }
}
