package io.agenticbox;

import java.util.ArrayDeque;
import java.util.Collections;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import java.util.function.Consumer;

/**
 * Receives token usage produced by failed model attempts.
 *
 * <p>Adapters can report provider usage for a response that ultimately failed. During a runner
 * attempt the usage is accumulated with that attempt. Outside an active request scope it is
 * attached to the throwable and consumed once by the runner, mirroring the TypeScript internal
 * failure-usage registry without exposing usage in error messages.
 */
public final class ModelFailureUsage {
    private static final Map<Throwable, Model.Usage> USAGE_BY_ERROR =
            Collections.synchronizedMap(new WeakHashMap<>());
    private static final ThreadLocal<ArrayDeque<Consumer<Model.Usage>>> REQUEST_SCOPES =
            ThreadLocal.withInitial(ArrayDeque::new);

    private ModelFailureUsage() {}

    /** Reports usage for the current request scope, or attaches it to {@code error}. */
    public static void report(Model.Request request, Throwable error, Model.Usage usage) {
        Objects.requireNonNull(error, "error");
        Objects.requireNonNull(usage, "usage");
        var scopes = REQUEST_SCOPES.get();
        if (!scopes.isEmpty()) {
            scopes.peek().accept(usage);
        } else {
            attach(error, usage);
        }
    }

    /** Attaches usage to an error; repeated reports for one error are added. */
    public static void attach(Throwable error, Model.Usage usage) {
        Objects.requireNonNull(error, "error");
        Objects.requireNonNull(usage, "usage");
        synchronized (USAGE_BY_ERROR) {
            var existing = USAGE_BY_ERROR.get(error);
            USAGE_BY_ERROR.put(error, existing == null ? usage : existing.plus(usage));
        }
    }

    /** Removes and returns usage attached to the error, if any. */
    public static Model.Usage consume(Throwable error) {
        if (error == null) return null;
        synchronized (USAGE_BY_ERROR) {
            return USAGE_BY_ERROR.remove(error);
        }
    }

    /**
     * Opens a synchronous request-reporting scope. The runner owns this scope; adapters should
     * normally call {@link #report(Model.Request, Throwable, Model.Usage)} rather than opening one.
     */
    public static AutoCloseable openRequestScope(
            Model.Request request, Consumer<Model.Usage> recorder) {
        Objects.requireNonNull(recorder, "recorder");
        var scopes = REQUEST_SCOPES.get();
        scopes.push(recorder);
        var closed = new boolean[1];
        return () -> {
            if (closed[0]) return;
            closed[0] = true;
            var removed = scopes.pop();
            if (removed != recorder) {
                throw new IllegalStateException("Model failure-usage scopes must close in LIFO order");
            }
            if (scopes.isEmpty()) REQUEST_SCOPES.remove();
        };
    }
}
