package io.agenticbox;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public interface Session {
    String id();
    Snapshot snapshot();
    boolean append(long expectedRevision, List<Model.Item> items);

    /** Prepares one stored item for model input; provider-specific sessions may override. */
    default Model.Item prepareHistoryItemForModelInput(Model.Item item) {
        return item;
    }

    /** Normalizes provider-specific item fields before checkpoint content comparison. */
    default List<Model.Item> prepareHistoryItemsForPersistenceComparison(List<Model.Item> items) {
        return items;
    }

    default List<Model.Item> getItems() { return snapshot().items(); }
    default List<Model.Item> getItems(int limit) {
        var items = getItems();
        return items.subList(items.size() - Math.min(items.size(), Math.max(0, limit)), items.size());
    }

    interface Editable extends Session {
        void addItems(List<Model.Item> items);
        Optional<Model.Item> popItem();
        void clearSession();
        boolean rewrite(long expectedRevision, List<HistoryMutations.ReplaceFunctionCall> mutations);
        void applyHistoryTransaction(String operationId, HistoryTransaction transaction);
    }

    record Snapshot(long revision, List<Model.Item> items) {
        public Snapshot { items = List.copyOf(items); }
    }

    final class Memory implements Editable {
        private final String id;
        private final ArrayList<Model.Item> items;
        private final Map<String, HistoryTransaction> transactions = new HashMap<>();
        private long revision;
        public Memory() { this(UUID.randomUUID().toString(), List.of()); }
        public Memory(String id, List<Model.Item> initialItems) {
            if (id == null || id.isBlank()) throw new IllegalArgumentException("Session ID required");
            this.id = id;
            items = new ArrayList<>(List.copyOf(initialItems));
        }
        @Override public String id() { return id; }
        @Override public synchronized Snapshot snapshot() { return new Snapshot(revision, items); }
        @Override public synchronized boolean append(long expectedRevision, List<Model.Item> additions) {
            if (revision != expectedRevision) return false;
            addItems(additions);
            return true;
        }
        @Override public synchronized void addItems(List<Model.Item> additions) {
            if (items.addAll(List.copyOf(additions))) revision++;
        }
        @Override public synchronized Optional<Model.Item> popItem() {
            if (items.isEmpty()) return Optional.empty();
            revision++;
            return Optional.of(items.remove(items.size() - 1));
        }
        @Override public synchronized void clearSession() {
            items.clear();
            transactions.clear();
            revision++;
        }
        @Override public synchronized boolean rewrite(long expectedRevision, List<HistoryMutations.ReplaceFunctionCall> mutations) {
            if (revision != expectedRevision) return false;
            var rewritten = HistoryMutations.apply(items, mutations);
            if (!items.equals(rewritten)) {
                items.clear();
                items.addAll(rewritten);
                revision++;
            }
            return true;
        }
        @Override public synchronized void applyHistoryTransaction(String operationId, HistoryTransaction transaction) {
            if (operationId == null || operationId.isBlank()) throw new IllegalArgumentException("Operation ID required");
            Objects.requireNonNull(transaction);
            var existing = transactions.get(operationId);
            if (existing != null) {
                if (!existing.equals(transaction)) throw new IllegalStateException("Operation ID already used for another transaction");
                return;
            }
            if (transaction instanceof HistoryTransaction.AppendItems append) {
                addItems(append.items());
            } else if (transaction instanceof HistoryTransaction.ReplaceSuffix replace) {
                int start = items.size() - replace.expectedSuffix().size();
                if (start < 0 || !items.subList(start, items.size()).equals(replace.expectedSuffix())) {
                    throw new IllegalStateException("Session history suffix no longer matches");
                }
                if (!replace.expectedSuffix().equals(replace.replacement())) {
                    items.subList(start, items.size()).clear();
                    items.addAll(replace.replacement());
                    revision++;
                }
            }
            transactions.put(operationId, transaction);
        }
    }
}
