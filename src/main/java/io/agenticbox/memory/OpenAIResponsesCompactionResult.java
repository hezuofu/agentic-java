package io.agenticbox.memory;

import io.agenticbox.RequestUsage;

/** Result of a compaction run, mirroring {@code OpenAIResponsesCompactionResult}. */
public record OpenAIResponsesCompactionResult(RequestUsage usage) {
    public OpenAIResponsesCompactionResult {
        if (usage == null) {
            throw new IllegalArgumentException("usage is required");
        }
    }
}
