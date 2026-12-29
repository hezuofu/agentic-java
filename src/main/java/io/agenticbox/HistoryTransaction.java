package io.agenticbox;

import java.util.List;

public sealed interface HistoryTransaction permits HistoryTransaction.AppendItems, HistoryTransaction.ReplaceSuffix {
    record AppendItems(List<Model.Item> items) implements HistoryTransaction {
        public AppendItems { items = List.copyOf(items); }
    }

    record ReplaceSuffix(List<Model.Item> expectedSuffix, List<Model.Item> replacement) implements HistoryTransaction {
        public ReplaceSuffix {
            expectedSuffix = List.copyOf(expectedSuffix);
            replacement = List.copyOf(replacement);
        }
    }
}
