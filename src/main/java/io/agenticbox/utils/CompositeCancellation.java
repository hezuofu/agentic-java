package io.agenticbox.utils;

import io.agenticbox.Cancellation;
import java.util.List;
import java.util.Objects;

/**
 * Composite cancellation mirroring {@code combineAbortSignals} in
 * {@code src/utils/abortSignals.ts} at the closest JVM contract.
 *
 * <p>The TypeScript helper subscribes to {@code abort} events and aborts a combined signal as
 * soon as any input aborts. The JVM {@link Cancellation} primitive has no listener channel, so
 * composition happens at observation time: {@link #check()} throws when any source is
 * cancelled and {@link #isCancelled()} reflects the OR of the sources. {@link #cancel()}
 * cancels every source so a composite cancellation is always reflected by its inputs. Because
 * {@code Cancellation} is a final class without a listener hook, a composite cannot be passed
 * as a request's {@code Cancellation} directly; call sites that can observe it should use
 * {@link #check()} / {@link #isCancelled()}.
 */
public final class CompositeCancellation {
    private final List<Cancellation> sources;

    private CompositeCancellation(List<Cancellation> sources) {
        this.sources = sources;
    }

    /** Creates a composite from the given sources. */
    public static CompositeCancellation of(Cancellation... sources) {
        Objects.requireNonNull(sources, "sources");
        for (Cancellation source : sources) {
            Objects.requireNonNull(source, "source");
        }
        return new CompositeCancellation(List.of(sources));
    }

    /** Creates a composite from an immutable copy of the given sources. */
    public static CompositeCancellation of(List<Cancellation> sources) {
        return new CompositeCancellation(List.copyOf(Objects.requireNonNull(sources, "sources")));
    }

    /** The composed sources. */
    public List<Cancellation> sources() {
        return sources;
    }

    /** Cancels every source; the composite is then cancelled. */
    public void cancel() {
        for (Cancellation source : sources) {
            source.cancel();
        }
    }

    /** Returns {@code true} when any source is cancelled. */
    public boolean isCancelled() {
        for (Cancellation source : sources) {
            if (source.isCancelled()) {
                return true;
            }
        }
        return false;
    }

    /** Throws when any source is cancelled (or the current thread is interrupted). */
    public void check() {
        for (Cancellation source : sources) {
            source.check();
        }
    }
}
