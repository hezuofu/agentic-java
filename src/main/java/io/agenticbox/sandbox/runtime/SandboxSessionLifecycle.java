package io.agenticbox.sandbox.runtime;

import java.util.Map;
import java.util.Objects;

/**
 * Optional session lifecycle surface, mirroring the optional members of {@code SandboxSession} in
 * {@code sandbox/session.ts} ({@code preStop} / {@code stop} / {@code shutdown} / {@code delete} /
 * {@code registerPreStopHook} / {@code runPreStopHooks}).
 *
 * <p>These live in a separate interface on purpose: the JVM {@link
 * io.agenticbox.sandbox.session.SandboxSession} SPI stays minimal, and a backend that supports
 * lifecycle hooks implements this one. The "is the member present?" checks of TypeScript become
 * {@code instanceof} checks here, which is the JVM equivalent of testing for an optional method.
 */
public interface SandboxSessionLifecycle {

    /** A cleanup hook. */
    @FunctionalInterface
    interface PreStopHook {
        void run() throws Exception;
    }

    /** Options handed to the lifecycle calls; {@code reason} defaults to {@code cleanup}. */
    record LifecycleOptions(String reason, Map<String, Object> extra) {
        public LifecycleOptions {
            reason = reason == null || reason.isEmpty() ? "cleanup" : reason;
            extra = extra == null ? Map.of() : Map.copyOf(extra);
        }

        public LifecycleOptions(String reason) {
            this(reason, null);
        }

        public static LifecycleOptions cleanup() {
            return new LifecycleOptions("cleanup");
        }

        public static LifecycleOptions of(Object reason) {
            return new LifecycleOptions(Objects.toString(reason, null));
        }
    }

    /**
     * Registers a provider-managed hook, returning a disposer, or {@code null} when the backend
     * cannot manage hooks itself — exactly the {@code (() => void) | void} return in TypeScript.
     */
    default Runnable registerPreStopHook(PreStopHook hook) {
        return null;
    }

    default void runPreStopHooks() throws Exception {
    }

    default void preStop(LifecycleOptions options) throws Exception {
    }

    default void stop(LifecycleOptions options) throws Exception {
    }

    default void shutdown(LifecycleOptions options) throws Exception {
    }

    default void delete(LifecycleOptions options) throws Exception {
    }
}
