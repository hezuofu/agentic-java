package io.agenticbox;

import java.util.ArrayList;
import java.util.List;

public final class HistoryMutations {
    private HistoryMutations() {}

    public record ReplaceFunctionCall(String callId, Model.Item replacement) {
        public ReplaceFunctionCall {
            if (callId == null || callId.isBlank()) throw new IllegalArgumentException("Call ID required");
            if (replacement == null || replacement.kind() != Model.Kind.TOOL_CALL) {
                throw new IllegalArgumentException("Replacement must be a tool call");
            }
        }
    }

    public static List<Model.Item> apply(List<Model.Item> items, List<ReplaceFunctionCall> mutations) {
        var result = List.copyOf(items);
        for (var mutation : List.copyOf(mutations)) {
            var next = new ArrayList<Model.Item>(result.size());
            boolean replaced = false;
            for (var item : result) {
                if (item.kind() == Model.Kind.TOOL_CALL && mutation.callId().equals(item.id())) {
                    if (!replaced) next.add(mutation.replacement());
                    replaced = true;
                } else {
                    next.add(item);
                }
            }
            result = List.copyOf(next);
        }
        return result;
    }
}
