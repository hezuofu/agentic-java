package io.agenticbox.utils;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * A plain in-memory {@link EventEmitterDelegate.EventEmitter}, the JVM stand-in for the
 * {@code RuntimeEventEmitter} that {@code AgentHooks} and {@code RunHooks} wrap in
 * {@code src/lifecycle.ts}.
 *
 * <p>Listeners are stored per event name in registration order. {@code once} listeners are removed
 * before the handler runs, so a listener that re-registers itself is not fired again for the same
 * event. Emission is returned as {@code true} when at least one listener ran.</p>
 */
public final class InMemoryEventEmitter implements EventEmitterDelegate.EventEmitter {

    private final Map<String, List<Consumer<Object[]>>> listeners = new LinkedHashMap<>();
    private final Map<String, List<Consumer<Object[]>>> onceListeners = new LinkedHashMap<>();

    @Override
    public synchronized EventEmitterDelegate.EventEmitter on(String type, Consumer<Object[]> listener) {
        if (listener != null) {
            listeners.computeIfAbsent(type, ignored -> new ArrayList<>()).add(listener);
        }
        return this;
    }

    @Override
    public synchronized EventEmitterDelegate.EventEmitter off(String type, Consumer<Object[]> listener) {
        removeFrom(listeners, type, listener);
        removeFrom(onceListeners, type, listener);
        return this;
    }

    @Override
    public synchronized EventEmitterDelegate.EventEmitter once(String type, Consumer<Object[]> listener) {
        if (listener != null) {
            onceListeners.computeIfAbsent(type, ignored -> new ArrayList<>()).add(listener);
        }
        return this;
    }

    @Override
    public boolean emit(String type, Object... args) {
        List<Consumer<Object[]>> persistent;
        List<Consumer<Object[]>> oneShot;
        synchronized (this) {
            persistent = new ArrayList<>(listeners.getOrDefault(type, List.of()));
            oneShot = new ArrayList<>(onceListeners.getOrDefault(type, List.of()));
            onceListeners.remove(type);
        }
        for (Consumer<Object[]> listener : oneShot) {
            listener.accept(args);
        }
        for (Consumer<Object[]> listener : persistent) {
            listener.accept(args);
        }
        return !persistent.isEmpty() || !oneShot.isEmpty();
    }

    /** Number of listeners currently registered for an event name. */
    public synchronized int listenerCount(String type) {
        return listeners.getOrDefault(type, List.of()).size()
                + onceListeners.getOrDefault(type, List.of()).size();
    }

    /** Drops every listener for every event. */
    public synchronized void removeAllListeners() {
        listeners.clear();
        onceListeners.clear();
    }

    private static void removeFrom(
            Map<String, List<Consumer<Object[]>>> registry, String type, Consumer<Object[]> listener) {
        List<Consumer<Object[]>> registered = registry.get(type);
        if (registered == null) {
            return;
        }
        registered.removeIf(candidate -> candidate == listener);
        if (registered.isEmpty()) {
            registry.remove(type);
        }
    }
}
