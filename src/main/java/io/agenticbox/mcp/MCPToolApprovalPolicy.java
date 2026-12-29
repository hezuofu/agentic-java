package io.agenticbox.mcp;

import com.fasterxml.jackson.databind.JsonNode;
import io.agenticbox.Agent;
import java.util.Objects;

/**
 * Consuming-agent policy for local MCP tool calls, mirroring
 * {@code MCPToolApprovalPolicy}'s callback form.
 *
 * <p>The callback receives the original server/tool identity rather than the
 * possibly server-qualified public function name. Applications remain
 * responsible for deciding whether a server's annotations are trustworthy.
 */
@FunctionalInterface
public interface MCPToolApprovalPolicy {
    boolean required(Agent.Context context, Tool tool) throws Exception;

    /** The original MCP tool definition visible to an approval policy. */
    record Tool(String name, JsonNode annotations, MCPServer server) {
        public Tool {
            Objects.requireNonNull(name);
            Objects.requireNonNull(server);
            annotations = annotations == null ? null : annotations.deepCopy();
        }

        @Override
        public JsonNode annotations() {
            return annotations == null ? null : annotations.deepCopy();
        }
    }
}
