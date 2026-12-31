package io.agenticbox.mcp;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Produces SDK-only custom data for MCP tool output items. Mirrors
 * {@code MCPToolCustomDataExtractor}, which specializes
 * {@code ToolOutputCustomDataExtractor<MCPToolCustomDataContext>}.
 *
 * <p>Returning null (or an empty object, which {@link io.agenticbox.utils.ToolOutputCustomData}
 * normalizes away) means no custom data is attached.</p>
 */
@FunctionalInterface
public interface MCPToolCustomDataExtractor {

    JsonNode extract(MCPToolCustomDataContext context) throws Exception;
}
