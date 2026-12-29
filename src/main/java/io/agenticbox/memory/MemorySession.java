package io.agenticbox.memory;

import io.agenticbox.Model;
import io.agenticbox.error.UserError;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Simple in-memory session store intended for demos or tests, mirroring
 * {@code MemorySession} in {@code packages/agentic/src/memory/memorySession.ts}.
 *
 * <p>Implements history rewrite and atomic/idempotent history transactions.
 * Items are deep-cloned on read and write so external mutation never affects the
 * stored history. The sensitive-data redaction flag defaults to {@code false}
 * (payloads are logged), mirroring the SDK default.</p>
 */
public class MemorySession implements Session.SessionHistoryRewriteAwareSession,
        Session.SessionHistoryTransactionAwareSession {

    private final String sessionId;
    private final List<Model.Item> items = new ArrayList<>();
    private final Map<String, SessionHistoryTransaction> appliedHistoryTransactions = new HashMap<>();
    private boolean sensitiveDataRedacted;

    public MemorySession() {
        this(UUID.randomUUID().toString(), List.of());
    }

    public MemorySession(String sessionId) {
        this(sessionId, List.of());
    }

    public MemorySession(String sessionId, List<Model.Item> initialItems) {
        if (sessionId == null || sessionId.isBlank()) {
            throw new UserError("Session ID required");
        }
        this.sessionId = sessionId;
        this.items.addAll(MemoryItems.cloneItems(initialItems));
    }

    @Override public String getSessionId() {
        return sessionId;
    }

    public boolean sensitiveDataRedacted() {
        return sensitiveDataRedacted;
    }

    public MemorySession sensitiveDataRedacted(boolean value) {
        this.sensitiveDataRedacted = value;
        return this;
    }

    @Override public List<Model.Item> getItems() {
        List<Model.Item> cloned = MemoryItems.cloneItems(items);
        if (!sensitiveDataRedacted) {
            MemoryLog.debug("Getting items from memory session (" + sessionId + "): " + cloned);
        }
        return cloned;
    }

    @Override public List<Model.Item> getItems(int limit) {
        if (limit <= 0) {
            return List.of();
        }
        int start = Math.max(items.size() - limit, 0);
        List<Model.Item> cloned = MemoryItems.cloneItems(items.subList(start, items.size()));
        if (!sensitiveDataRedacted) {
            MemoryLog.debug("Getting items from memory session (" + sessionId + "): " + cloned);
        }
        return cloned;
    }

    @Override public void addItems(List<Model.Item> additions) {
        if (additions == null || additions.isEmpty()) {
            return;
        }
        List<Model.Item> cloned = MemoryItems.cloneItems(additions);
        if (!sensitiveDataRedacted) {
            MemoryLog.debug("Adding items to memory session (" + sessionId + "): " + cloned);
        }
        items.addAll(cloned);
    }

    @Override public Optional<Model.Item> popItem() {
        if (items.isEmpty()) {
            return Optional.empty();
        }
        Model.Item item = items.remove(items.size() - 1);
        Model.Item cloned = MemoryItems.cloneItem(item);
        if (!sensitiveDataRedacted) {
            MemoryLog.debug("Popping item from memory session (" + sessionId + "): " + cloned);
        }
        return Optional.of(cloned);
    }

    @Override public void clearSession() {
        MemoryLog.debug("Clearing memory session (" + sessionId + ")");
        items.clear();
        appliedHistoryTransactions.clear();
    }

    @Override public void applyHistoryMutations(SessionHistoryRewriteArgs args) {
        if (args == null || args.mutations().isEmpty()) {
            return;
        }
        List<Model.Item> next = HistoryMutations.applySessionHistoryMutations(items, args.mutations());
        items.clear();
        items.addAll(next);
    }

    @Override public void applyHistoryTransaction(SessionHistoryTransactionArgs args) {
        SessionHistoryTransactionArgs snapshot = snapshotArgs(args);
        SessionHistoryTransaction existing = appliedHistoryTransactions.get(snapshot.operationId());
        if (existing != null) {
            if (!MemoryItems.structurallyEqual(existing, snapshot.transaction())) {
                throw new UserError("Session history operation was already applied with a different transaction.");
            }
            return; // idempotent replay
        }

        List<Model.Item> nextItems;
        if (snapshot.transaction() instanceof SessionHistoryTransaction.AppendItems append) {
            nextItems = new ArrayList<>(items);
            nextItems.addAll(MemoryItems.cloneItems(append.items()));
        } else if (snapshot.transaction() instanceof SessionHistoryTransaction.ReplaceSuffix replace) {
            int suffixStart = items.size() - replace.expectedSuffix().size();
            List<Model.Item> actualSuffix = suffixStart < 0 ? List.of() : List.copyOf(items.subList(suffixStart, items.size()));
            List<Model.Item> actualSuffixSnapshot = MemoryItems.trySnapshotItems(actualSuffix);
            if (suffixStart < 0 || actualSuffixSnapshot == null
                    || !MemoryItems.structurallyEqual(actualSuffixSnapshot, replace.expectedSuffix())) {
                throw new UserError("Session history suffix no longer matches the transaction precondition.");
            }
            nextItems = new ArrayList<>(items.subList(0, suffixStart));
            nextItems.addAll(MemoryItems.cloneItems(replace.replacement()));
        } else {
            throw new UserError("Unsupported session history transaction type.");
        }

        Map<String, SessionHistoryTransaction> nextTransactions = new HashMap<>(appliedHistoryTransactions);
        nextTransactions.put(snapshot.operationId(), snapshot.transaction());

        items.clear();
        items.addAll(nextItems);
        appliedHistoryTransactions.clear();
        appliedHistoryTransactions.putAll(nextTransactions);
    }

    private SessionHistoryTransactionArgs snapshotArgs(SessionHistoryTransactionArgs args) {
        if (args == null) {
            throw new UserError("Session history transaction arguments are invalid.");
        }
        if (args.operationId() == null || args.operationId().trim().isEmpty()) {
            throw new UserError("Session history transaction operationId must be a non-empty string.");
        }
        SessionHistoryTransaction transaction = args.transaction();
        if (transaction == null) {
            throw new UserError("Session history transaction must be an object.");
        }
        if (transaction instanceof SessionHistoryTransaction.AppendItems append) {
            if (append.items() == null) {
                throw new UserError("Session history append transaction fields are invalid.");
            }
            MemoryItems.snapshotItems(append.items());
        } else if (transaction instanceof SessionHistoryTransaction.ReplaceSuffix replace) {
            if (replace.expectedSuffix() == null || replace.replacement() == null) {
                throw new UserError("Session history suffix transaction fields are invalid.");
            }
            MemoryItems.snapshotItems(replace.expectedSuffix());
            MemoryItems.snapshotItems(replace.replacement());
        } else {
            throw new UserError("Unsupported session history transaction type.");
        }
        return new SessionHistoryTransactionArgs(args.operationId(), transaction);
    }
}
