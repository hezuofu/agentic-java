package io.agenticbox.memory;

import io.agenticbox.Model;
import java.util.List;

/** Successful process-local model exchange supplied to automatic compaction. */
public record OpenAIResponsesCompactionModelExchange(
        List<Model.Item> items,
        String responseId,
        String reasoningItemIdPolicy,
        Boolean replayedRetainedUsers) {

    public OpenAIResponsesCompactionModelExchange(List<Model.Item> items, String responseId) {
        this(items, responseId, null, null);
    }

    public OpenAIResponsesCompactionModelExchange {
        items = List.copyOf(items);
        if (reasoningItemIdPolicy != null
                && !reasoningItemIdPolicy.equals("preserve")
                && !reasoningItemIdPolicy.equals("omit")) {
            throw new IllegalArgumentException("reasoningItemIdPolicy must be preserve or omit");
        }
    }
}
