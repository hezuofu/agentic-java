package io.agenticbox.sandbox.mount;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.error.SandboxProviderError;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;

/**
 * Per-session-state guards for privileged manifest transitions. Mirrors the
 * state side tables of {@code mountSecurity.ts}:
 * {@code markSandboxSessionStateUnsafe}, {@code isSandboxSessionStateUnsafe},
 * {@code assertSandboxSessionStateUsable},
 * {@code withExclusiveSandboxManifestMutation},
 * {@code withExclusiveSandboxStateInspection},
 * {@code captureSandboxStateGeneration} and
 * {@code assertSandboxStateGenerationUnchanged}.
 *
 * <p>All bookkeeping is keyed by <b>object identity</b>, exactly like the
 * {@code WeakMap}/{@code WeakSet} upstream: two session states that merely look
 * equal must not share an unsafe flag, a lifetime or a generation counter.
 * Java's collections do not drop keys on their own, so {@link #forget(Object)}
 * exists to release a finished state.</p>
 *
 * <p>Exclusive access is modelled as a per-state queue of futures. The TS
 * implementation awaits the previous tail before running the operation, which
 * makes the guard <b>not reentrant</b> — an exclusive block nested inside
 * another one deadlocks there too, so this port does not paper over it with a
 * reentrant lock.</p>
 */
public final class SandboxStateAccess {

    /** Marker for provider state that must not be resumed. Mirrors the TS constant. */
    public static final String NON_RESUMABLE_MOUNT_AUTHORITY_KEY =
            "__openaiAgentsNonResumableMountAuthority";

    private static final Map<Object, Boolean> UNSAFE =
            Collections.synchronizedMap(new IdentityHashMap<>());
    private static final Map<Object, Integer> PENDING_MUTATIONS =
            Collections.synchronizedMap(new IdentityHashMap<>());
    private static final Map<Object, Long> GENERATIONS =
            Collections.synchronizedMap(new IdentityHashMap<>());
    private static final Map<Object, CompletableFuture<Void>> TAILS =
            Collections.synchronizedMap(new IdentityHashMap<>());

    private SandboxStateAccess() {}

    /** Mirrors {@code markSandboxSessionStateUnsafe}. */
    public static void markUnsafe(Object state) {
        requireState(state);
        UNSAFE.put(state, Boolean.TRUE);
    }

    /** Mirrors {@code isSandboxSessionStateUnsafe}. */
    public static boolean isUnsafe(Object state) {
        requireState(state);
        return UNSAFE.containsKey(state);
    }

    /**
     * Mirrors {@code assertSandboxSessionStateUsable}: refuses to touch a state
     * whose privileged transition failed after provider side effects may have
     * started. There is no recovery path by design — the session must be
     * discarded instead of inspected.
     */
    public static void assertUsable(Object state) {
        requireState(state);
        if (!isUnsafe(state)) {
            return;
        }
        throw new SandboxProviderError(
                "Sandbox session is unavailable because a privileged manifest transition failed "
                        + "after provider side effects may have started.",
                Map.of("operation", "manifest transition"));
    }

    /**
     * Mirrors {@code captureSandboxStateGeneration}. Reading state while a
     * mutation is still in flight is refused: the caller would capture a
     * generation that is about to change.
     */
    public static long captureGeneration(Object state) {
        assertUsable(state);
        if (pendingMutations(state) > 0) {
            throw new UserError(
                    "Sandbox state cannot be inspected while a manifest mutation is in progress.");
        }
        return generation(state);
    }

    /** Mirrors {@code assertSandboxStateGenerationUnchanged}. */
    public static void assertGenerationUnchanged(Object state, long generation) {
        assertUsable(state);
        if (pendingMutations(state) > 0 || generation(state) != generation) {
            throw new UserError(
                    "Sandbox manifest changed while session state was being inspected.");
        }
    }

    /**
     * Runs {@code operation} as a manifest mutation: the generation is bumped
     * <b>before</b> the operation and again in a {@code finally}, so a reader that
     * captured a generation cannot validate a read that straddles the mutation,
     * even when the mutation fails.
     */
    public static <T> CompletableFuture<T> withExclusiveManifestMutation(
            Object state, Supplier<CompletableFuture<T>> operation) {
        requireState(state);
        synchronized (PENDING_MUTATIONS) {
            PENDING_MUTATIONS.put(state, pendingMutations(state) + 1);
            GENERATIONS.put(state, generation(state) + 1);
        }
        CompletableFuture<T> result = withExclusiveStateAccess(state, operation);
        return result.handle((value, failure) -> {
            synchronized (PENDING_MUTATIONS) {
                int remaining = pendingMutations(state) - 1;
                if (remaining > 0) {
                    PENDING_MUTATIONS.put(state, remaining);
                } else {
                    PENDING_MUTATIONS.remove(state);
                }
                GENERATIONS.put(state, generation(state) + 1);
            }
            if (failure != null) {
                throw new CompletionException(unwrap(failure));
            }
            return value;
        });
    }

    /** Mirrors {@code withExclusiveSandboxStateInspection}: queueing without a generation bump. */
    public static <T> CompletableFuture<T> withExclusiveStateInspection(
            Object state, Supplier<CompletableFuture<T>> operation) {
        return withExclusiveStateAccess(state, operation);
    }

    /** Current generation for {@code state}; 0 before the first mutation. */
    public static long generation(Object state) {
        requireState(state);
        Long value = GENERATIONS.get(state);
        return value == null ? 0L : value;
    }

    /** Number of manifest mutations currently in flight for {@code state}. */
    public static int pendingMutations(Object state) {
        requireState(state);
        Integer value = PENDING_MUTATIONS.get(state);
        return value == null ? 0 : value;
    }

    /** Releases every side table entry for {@code state}; the TS WeakMaps would collect it. */
    public static void forget(Object state) {
        requireState(state);
        UNSAFE.remove(state);
        PENDING_MUTATIONS.remove(state);
        GENERATIONS.remove(state);
        TAILS.remove(state);
    }

    private static <T> CompletableFuture<T> withExclusiveStateAccess(
            Object state, Supplier<CompletableFuture<T>> operation) {
        requireState(state);
        if (operation == null) {
            throw new IllegalArgumentException("Exclusive access needs an operation.");
        }
        assertUsable(state);
        CompletableFuture<Void> previous;
        CompletableFuture<Void> turn = new CompletableFuture<>();
        CompletableFuture<Void> tail;
        synchronized (TAILS) {
            previous = TAILS.getOrDefault(state, CompletableFuture.completedFuture(null));
            // A failed previous turn must not cancel the queue, so failures collapse to null
            // before the next turn is chained on.
            tail = previous.handle((ignored, failure) -> null).thenCombine(turn, (a, b) -> null);
            TAILS.put(state, tail);
        }
CompletableFuture<T> result = previous.handle((ignored, failure) -> null)
                .thenCompose(ignored -> {
                    assertUsable(state);
                    CompletableFuture<T> next = operation.get();
                    if (next == null) {
                        throw new IllegalStateException("Exclusive operation returned no future.");
                    }
                    return next;
                });
        return result.whenComplete((value, failure) -> {
            turn.complete(null);
            synchronized (TAILS) {
                if (TAILS.get(state) == tail) {
                    TAILS.remove(state);
                }
            }
        });
    }

    private static Throwable unwrap(Throwable failure) {
        if (failure instanceof CompletionException && failure.getCause() != null) {
            return failure.getCause();
        }
        return failure;
    }

    private static void requireState(Object state) {
        if (state == null) {
            throw new IllegalArgumentException("Sandbox session state must be provided.");
        }
    }
}
