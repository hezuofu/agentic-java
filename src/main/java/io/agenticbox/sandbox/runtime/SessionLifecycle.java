package io.agenticbox.sandbox.runtime;

import io.agenticbox.sandbox.session.SandboxSession;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pre-stop hook bookkeeping and cleanup sequencing, mirrored from
 * {@code sandbox/runtime/sessionLifecycle.ts}.
 *
 * <p>Three behaviours are load-bearing and easy to get wrong:
 * <ul>
 *   <li>hooks run <strong>once</strong> per registration cycle; registering another hook re-arms
 *       them, which is why {@code ran} is reset on every {@code register};</li>
 *   <li>a failing hook does not abort the rest — every hook runs and the <strong>first</strong> error
 *       is rethrown afterwards;</li>
 *   <li>{@code cleanup} calls preStop, then stop/shutdown/delete when the backend has them, and only
 *       falls back to {@code close()} when none of those three ran. Errors are likewise collected,
 *       first one wins, and later steps still run.</li>
 * </ul>
 *
 * <p>The TS code monkey-patches {@code session.close/stop/...} so that a direct call also triggers
 * hooks. Interfaces cannot be patched that way, so on the JVM hooks run through the helpers below:
 * a caller that closes a session directly bypasses them. That difference is deliberate and
 * documented here rather than hidden behind a wrapper.
 */
public final class SessionLifecycle {

    private static final class State {
        final Set<SandboxSessionLifecycle.PreStopHook> hooks = new LinkedHashSet<>();
        boolean ran;
    }

    private static final Map<SandboxSession, State> STATES = new IdentityHashMap<>();

    private SessionLifecycle() {
    }

    /** Registers a hook; the returned action unregisters it. */
    public static Runnable register(SandboxSession session, SandboxSessionLifecycle.PreStopHook hook) {
        if (session == null || hook == null) {
            throw new IllegalArgumentException("session and hook must not be null");
        }
        State state = state(session);
        state.hooks.add(hook);
        state.ran = false;
        return () -> unregister(state, hook);
    }

    /** True when the session has anything to clean up: hooks or the mandatory close. */
    public static boolean hasCleanup(SandboxSession session) {
        return session != null;
    }

    /** Runs the managed hooks for this session if they have not run yet. */
    public static void runPreStopHooks(SandboxSession session) throws Exception {
        if (session == null) {
            return;
        }
        State state = STATES.get(session);
        if (state != null) {
            runHooks(state);
        }
        if (session instanceof SandboxSessionLifecycle lifecycle) {
            lifecycle.runPreStopHooks();
        }
    }

    /** Runs the pre-stop phase: managed hooks first, then the backend's own {@code preStop}. */
    public static void runPreStop(SandboxSession session, SandboxSessionLifecycle.LifecycleOptions options)
            throws Exception {
        Exception firstError = null;
        try {
            runPreStopHooks(session);
        } catch (Exception error) {
            firstError = error;
        }
        if (session instanceof SandboxSessionLifecycle lifecycle) {
            try {
                lifecycle.preStop(options);
            } catch (Exception error) {
                if (firstError == null) {
                    firstError = error;
                }
            }
        }
        if (firstError != null) {
            throw firstError;
        }
    }

    /**
     * Runs cleanup: pre-stop, then stop/shutdown/delete, and {@code close()} only when none of those
     * three was available.
     */
    public static void cleanup(SandboxSession session, SandboxSessionLifecycle.LifecycleOptions options)
            throws Exception {
        if (session == null) {
            return;
        }
        SandboxSessionLifecycle.LifecycleOptions resolved =
            options == null ? SandboxSessionLifecycle.LifecycleOptions.cleanup() : options;
        List<Exception> errors = new ArrayList<>();
        boolean usedStandardLifecycle = false;

        try {
            runPreStop(session, resolved);
        } catch (Exception error) {
            errors.add(error);
        }

        if (session instanceof SandboxSessionLifecycle lifecycle) {
            for (Step step : List.of(Step.STOP, Step.SHUTDOWN, Step.DELETE)) {
                // The TS code calls every present member, not just the first one.
                try {
                    switch (step) {
                        case STOP -> lifecycle.stop(resolved);
                        case SHUTDOWN -> lifecycle.shutdown(resolved);
                        case DELETE -> lifecycle.delete(resolved);
                    }
                    usedStandardLifecycle = usedStandardLifecycle || overrides(lifecycle, step);
                } catch (Exception error) {
                    errors.add(error);
                }
            }
        }

        if (!usedStandardLifecycle) {
            try {
                session.close();
            } catch (Exception error) {
                errors.add(error);
            }
        }

        if (!errors.isEmpty()) {
            throw errors.get(0);
        }
    }

    private enum Step {
        STOP, SHUTDOWN, DELETE
    }

    /** True when the backend actually implements the step rather than inheriting the no-op. */
    private static boolean overrides(SandboxSessionLifecycle lifecycle, Step step) {
        String name = switch (step) {
            case STOP -> "stop";
            case SHUTDOWN -> "shutdown";
            case DELETE -> "delete";
        };
        try {
            return lifecycle.getClass()
                .getMethod(name, SandboxSessionLifecycle.LifecycleOptions.class)
                .getDeclaringClass() != SandboxSessionLifecycle.class;
        } catch (NoSuchMethodException missing) {
            return false;
        }
    }

    private static void runHooks(State state) throws Exception {
        if (state.ran || state.hooks.isEmpty()) {
            return;
        }
        state.ran = true;
        Exception firstError = null;
        // Snapshot the hooks: a hook that unregisters itself (memory generation does after flushing)
        // would otherwise mutate the set mid-iteration.
        for (SandboxSessionLifecycle.PreStopHook hook : new ArrayList<>(state.hooks)) {
            try {
                hook.run();
            } catch (Exception error) {
                if (firstError == null) {
                    firstError = error;
                }
            }
        }
        if (firstError != null) {
            throw firstError;
        }
    }

    private static void unregister(State state, SandboxSessionLifecycle.PreStopHook hook) {
        state.hooks.remove(hook);
    }

    private static State state(SandboxSession session) {
        return STATES.computeIfAbsent(session, key -> new State());
    }
}
