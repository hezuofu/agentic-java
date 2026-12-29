package io.agenticbox.utils;

import java.util.function.Consumer;

/**
 * Event-emitter delegation mirroring {@code EventEmitterDelegate} in {@code src/lifecycle.ts}.
 *
 * <p>The TypeScript abstract class forwards {@code on}/{@code off}/{@code emit}/{@code once} to
 * a wrapped {@code EventEmitter}. The JVM port models events as {@code (type, args...)} with a
 * {@link String} event name and forwards every operation to the protected delegate.
 */
public abstract class EventEmitterDelegate {

    /** A minimal event emitter over {@code String}-keyed events. */
    public interface EventEmitter {
        EventEmitter on(String type, Consumer<Object[]> listener);

        EventEmitter off(String type, Consumer<Object[]> listener);

        EventEmitter once(String type, Consumer<Object[]> listener);

        /** Returns {@code true} when the event had at least one listener. */
        boolean emit(String type, Object... args);
    }

    /** The underlying emitter this delegate forwards to. */
    protected abstract EventEmitter eventEmitter();

    /** Registers a listener and returns the underlying emitter. */
    public EventEmitter on(String type, Consumer<Object[]> listener) {
        return eventEmitter().on(type, listener);
    }

    /** Unregisters a listener and returns the underlying emitter. */
    public EventEmitter off(String type, Consumer<Object[]> listener) {
        return eventEmitter().off(type, listener);
    }

    /** Registers a one-shot listener and returns the underlying emitter. */
    public EventEmitter once(String type, Consumer<Object[]> listener) {
        return eventEmitter().once(type, listener);
    }

    /** Emits an event, returning {@code true} when the event had at least one listener. */
    public boolean emit(String type, Object... args) {
        return eventEmitter().emit(type, args);
    }
}
