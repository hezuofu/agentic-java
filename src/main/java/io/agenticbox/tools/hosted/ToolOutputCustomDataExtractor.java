package io.agenticbox.tools.hosted;

import com.fasterxml.jackson.databind.JsonNode;

/**
 * Optional callback that attaches SDK-only custom data to the emitted tool
 * output item, mirroring {@code ToolOutputCustomDataExtractor} in src/tool.ts.
 */
@FunctionalInterface
public interface ToolOutputCustomDataExtractor {
    JsonNode extract(RunContext runContext, JsonNode toolCall, JsonNode output);
}
