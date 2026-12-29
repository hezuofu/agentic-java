package io.agenticbox.tool;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Agent;
import io.agenticbox.Model;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * Client-side tool search hooks, mirrored from {@code tool.ts}
 * ({@code attachClientToolSearchExecutor} / {@code getClientToolSearchExecutor} /
 * {@code getToolSearchRuntimeToolKey}).
 *
 * <p>The TS code hides the executor behind a {@code Symbol} property so it never reaches the wire.
 * The JVM equivalent is an identity-keyed side table: nothing is stored on {@link Model.ToolSpec},
 * so serializing a tool cannot leak the executor.
 */
public final class ToolSearchExecutors {

    /** Search request handed to a client executor. */
    public record SearchArgs(Agent.Context context, String query) {
    }

    /** A client-side executor returning the tools a search resolved to. */
    @FunctionalInterface
    public interface Executor {
        List<Agent.Tool> search(SearchArgs args) throws Exception;
    }

    private static final Map<Agent.Tool, Executor> EXECUTORS = new IdentityHashMap<>();

    private ToolSearchExecutors() {
    }

    /** Attaches an executor to a hosted tool and returns the same tool, as the TS API does. */
    public static Agent.Tool attach(Agent.Tool tool, Executor executor) {
        if (tool == null) {
            throw new IllegalArgumentException("tool must not be null");
        }
        if (executor == null) {
            EXECUTORS.remove(tool);
        } else {
            EXECUTORS.put(tool, executor);
        }
        return tool;
    }

    /** Returns the attached executor, or {@code null} when the tool carries none. */
    public static Executor get(Agent.Tool tool) {
        return tool == null ? null : EXECUTORS.get(tool);
    }

    public static void clear() {
        EXECUTORS.clear();
    }

    /**
     * Key used to deduplicate a tool inside a tool-search run.
     *
     * <p>Function tools use their qualified name (falling back to the plain name); hosted MCP tools
     * use {@code mcp:<server_label>}; everything else has no key and is never deduplicated.
     */
    public static String runtimeToolKey(Agent.Action action) {
        if (!(action instanceof Agent.Tool tool)) {
            return null;
        }
        Model.ToolSpec spec = tool.spec();
        JsonNode providerData = spec.providerData();
        if (providerData != null && providerData.isObject()) {
            JsonNode type = providerData.get("type");
            JsonNode serverLabel = providerData.get("server_label");
            if (type != null && "mcp".equals(type.asText())
                && serverLabel != null && serverLabel.isTextual()
                && !serverLabel.asText().isEmpty()) {
                return "mcp:" + serverLabel.asText();
            }
        }
        String name = spec.name();
        return name == null || name.isEmpty() ? null : name;
    }
}
