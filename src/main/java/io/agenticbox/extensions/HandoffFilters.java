package io.agenticbox.extensions;

import io.agenticbox.Model;
import java.util.List;

public final class HandoffFilters {
    private HandoffFilters() {}

    public static List<Model.Item> removeAllTools(List<Model.Item> history) {
        return history.stream().filter(item -> item.kind() != Model.Kind.TOOL_CALL
                && item.kind() != Model.Kind.TOOL_RESULT).toList();
    }
}
