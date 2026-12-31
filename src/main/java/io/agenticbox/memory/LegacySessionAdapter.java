package io.agenticbox.memory;

import io.agenticbox.Agent;
import io.agenticbox.Model;
import java.util.List;
import java.util.Objects;

/**
 * Adapts the TypeScript-shaped {@link Session} to the runner's optimistic
 * snapshot/append persistence contract.
 *
 * <p>For backends without a native revision token, the adapter detects changes
 * by comparing successive history snapshots. This is not a compare-and-swap
 * across separate processes; applications that need cross-process conflict
 * detection should implement {@link io.agenticbox.Session} directly on top of
 * their transactional store.
 */
public final class LegacySessionAdapter implements io.agenticbox.Session {
    private final Session delegate;
    private long revision;
    private List<Model.Item> lastItems;
    private java.util.function.Supplier<Agent.Context> runContextSupplier;

    private LegacySessionAdapter(Session delegate) {
        this.delegate = Objects.requireNonNull(delegate);
    }

    public static LegacySessionAdapter of(Session session) {
        return new LegacySessionAdapter(session);
    }

    /**
     * Binds the run context handed to a {@link Session.RunContextAwareSession} on every history
     * operation. The runner sets this so tenant-scoped sessions see the caller context and usage.
     */
    public synchronized void bindRunContext(
            java.util.function.Supplier<Agent.Context> supplier) {
        this.runContextSupplier = supplier;
    }

    private Agent.Context currentRunContext() {
        var supplier = runContextSupplier;
        return supplier == null ? null : supplier.get();
    }

    @SuppressWarnings("unchecked")
    private List<Model.Item> readItems() {
        var context = currentRunContext();
        if (context != null && delegate instanceof Session.RunContextAwareSession<?> raw
                && Boolean.TRUE.equals(raw.acceptsRunContext())) {
            return ((Session.RunContextAwareSession<Agent.Context>) raw)
                    .getItems(Integer.MAX_VALUE, context);
        }
        return delegate.getItems();
    }

    public Session delegate() {
        return delegate;
    }

    @Override
    public String id() {
        return delegate.getSessionId();
    }

    @Override
    public synchronized Snapshot snapshot() {
        List<Model.Item> current = List.copyOf(readItems());
        reconcile(current);
        return new Snapshot(revision, lastItems);
    }

    /** A legacy revision and the ownership receipt returned by the same live read. */
    public record OwnershipSnapshot(Snapshot snapshot, Object ownership) {
    }

    /** Reads history through the ownership-aware capability and updates the local revision. */
    public synchronized OwnershipSnapshot snapshotWithCompactionOwnership(Agent.Context context) {
        var aware = (Session.OpenAIResponsesCompactionOwnershipAwareSession) delegate;
        var read = aware.getItemsWithCompactionOwnership(context);
        reconcile(List.copyOf(read.items()));
        return new OwnershipSnapshot(new Snapshot(revision, lastItems), read.ownership());
    }

    /** Appends through the ownership-aware capability after checking the local revision. */
    public synchronized boolean appendWithCompactionOwnership(
            long expectedRevision, List<Model.Item> items, Object ownership, Agent.Context context) {
        Snapshot current = snapshot();
        if (current.revision() != expectedRevision) {
            return false;
        }
        List<Model.Item> additions = List.copyOf(items);
        if (additions.isEmpty()) {
            return true;
        }
        var aware = (Session.OpenAIResponsesCompactionOwnershipAwareSession) delegate;
        aware.addItemsWithCompactionOwnership(additions, ownership, context);
        lastItems = List.copyOf(readItems());
        revision++;
        return true;
    }

    private void reconcile(List<Model.Item> current) {
        if (lastItems == null) {
            lastItems = current;
        } else if (!current.equals(lastItems)) {
            revision++;
            lastItems = current;
        }
    }

    @Override
    public synchronized boolean append(long expectedRevision, List<Model.Item> items) {
        Snapshot current = snapshot();
        if (current.revision() != expectedRevision) {
            return false;
        }
        List<Model.Item> additions = List.copyOf(items);
        if (additions.isEmpty()) {
            return true;
        }
        var context = currentRunContext();
        if (context != null && delegate instanceof Session.RunContextAwareSession<?> raw
                && Boolean.TRUE.equals(raw.acceptsRunContext())) {
            ((Session.RunContextAwareSession<Agent.Context>) raw).addItems(additions, context);
        } else {
            delegate.addItems(additions);
        }
        lastItems = List.copyOf(readItems());
        revision++;
        return true;
    }

    @Override
    public Model.Item prepareHistoryItemForModelInput(Model.Item item) {
        return delegate.prepareHistoryItemForModelInput(item);
    }

    @Override
    public List<Model.Item> prepareHistoryItemsForPersistenceComparison(List<Model.Item> items) {
        return delegate.prepareHistoryItemsForPersistenceComparison(items);
    }
}
