package io.agenticbox.state;

import com.fasterxml.jackson.databind.JsonNode;
import java.util.Map;

/** Persisted approval decisions for one tool call or approval key. */
public record ApprovalRecord(JsonNode approved, JsonNode rejected,
                             Map<String, String> messages, String stickyRejectMessage,
                             Boolean defaultDecision) {
    public ApprovalRecord {
        messages = messages == null ? Map.of() : Map.copyOf(messages);
    }
}
