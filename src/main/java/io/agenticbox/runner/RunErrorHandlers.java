package io.agenticbox.runner;

import io.agenticbox.error.MaxTurnsExceededException;
import io.agenticbox.error.ModelBehaviorException;
import io.agenticbox.error.ModelRefusalException;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * Per-kind run error handlers plus a fallback, mirroring {@code RunErrorHandlers} and
 * {@code resolveRunErrorHandler} in {@code src/runner/errorHandlers.ts}.
 *
 * <p>Resolution order matches the reference: an explicit kind wins over class inference; the
 * error must actually be an instance of that kind's exception; the kind-specific handler wins over
 * the fallback; and an error object is only ever offered to one handler, so a handler that throws
 * cannot loop. <b>Gap:</b> the reference first calls
 * {@code invalidateAcceptedResponseReplayEvidence(state)}, which drops {@code _lastProcessedResponse}
 * when the state sits on an interruption checkpoint flagged {@code responseAccepted}. That flag, and
 * the accepted-response checkpoint family it belongs to ({@code isAcceptedResponseCheckpoint},
 * {@code markAcceptedResponseProcessingStarted/FinalizationStarted}, the server-ownership asserts),
 * do not exist in this port: an interrupted JVM run is resumed from its reconstructed frames instead
 * of replaying a cached accepted response, so there is no evidence to invalidate here.</p>
 */
public final class RunErrorHandlers {

    private final Map<RunErrorKind, RunErrorHandler> handlers;
    private final RunErrorHandler fallback;
    private final Set<Exception> attempted =
            Collections.synchronizedSet(Collections.newSetFromMap(new IdentityHashMap<>()));

    private RunErrorHandlers(Map<RunErrorKind, RunErrorHandler> handlers, RunErrorHandler fallback) {
        this.handlers = Collections.unmodifiableMap(new LinkedHashMap<>(handlers));
        this.fallback = fallback;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** Handlers keyed by kind; the fallback is not included. */
    public Map<RunErrorKind, RunErrorHandler> handlers() {
        return handlers;
    }

    /** The fallback handler, or {@code null}. */
    public RunErrorHandler fallback() {
        return fallback;
    }

    public boolean isEmpty() {
        return handlers.isEmpty() && fallback == null;
    }

    /** Resolves the handler for {@code error}, inferring the kind from its class. */
    public Optional<Resolution> resolve(Exception error) {
        return resolve(error, null);
    }

    /**
     * Resolves the handler for {@code error}. A successful resolution records the error as
     * attempted, so a second call for the same object resolves to nothing.
     */
    public Optional<Resolution> resolve(Exception error, RunErrorKind explicitKind) {
        if (error == null) {
            return Optional.empty();
        }
        RunErrorKind kind = explicitKind != null ? explicitKind : inferKind(error);
        if (kind == null || !matches(kind, error)) {
            return Optional.empty();
        }
        RunErrorHandler handler = handlers.get(kind);
        if (handler == null) {
            handler = fallback;
        }
        if (handler == null || attempted.contains(error)) {
            return Optional.empty();
        }
        attempted.add(error);
        return Optional.of(new Resolution(kind, handler));
    }

    /**
     * Infers the kind from the exception class; {@code null} when no handler kind applies. A
     * {@link io.agenticbox.RunException} of kind {@code MAX_TURNS} counts as the turn-budget
     * failure, because that is how this port reports the budget the reference spends a
     * {@code MaxTurnsExceededError} on.
     */
    public static RunErrorKind inferKind(Exception error) {
        if (error instanceof MaxTurnsExceededException) {
            return RunErrorKind.MAX_TURNS;
        }
        if (error instanceof io.agenticbox.RunException run
                && run.kind() == io.agenticbox.RunException.Kind.MAX_TURNS) {
            return RunErrorKind.MAX_TURNS;
        }
        if (error instanceof ModelRefusalException) {
            return RunErrorKind.MODEL_REFUSAL;
        }
        if (error instanceof ModelBehaviorException) {
            return RunErrorKind.INVALID_FINAL_OUTPUT;
        }
        return null;
    }

    /** Whether {@code error} is an instance of the exception backing {@code kind}. */
    public static boolean matches(RunErrorKind kind, Exception error) {
        return switch (kind) {
            case MAX_TURNS -> error instanceof MaxTurnsExceededException
                    || (error instanceof io.agenticbox.RunException run
                            && run.kind() == io.agenticbox.RunException.Kind.MAX_TURNS);
            case MODEL_REFUSAL -> error instanceof ModelRefusalException;
            case INVALID_FINAL_OUTPUT -> error instanceof ModelBehaviorException;
        };
    }

    /** A resolved handler together with the kind it was chosen for. */
    public record Resolution(RunErrorKind kind, RunErrorHandler handler) {
        /** Invokes the handler, mapping a {@code null} return to "declined". */
        public Optional<RunErrorHandlerResult> invoke(RunErrorHandlerInput input) throws Exception {
            return Optional.ofNullable(handler.handle(input));
        }
    }

    /** Collects handlers per kind plus an optional fallback. */
    public static final class Builder {
        private final Map<RunErrorKind, RunErrorHandler> handlers = new LinkedHashMap<>();
        private RunErrorHandler fallback;

        private Builder() {}

        public Builder on(RunErrorKind kind, RunErrorHandler handler) {
            if (kind == null || handler == null) {
                throw new NullPointerException("kind and handler are required");
            }
            handlers.put(kind, handler);
            return this;
        }

        public Builder maxTurns(RunErrorHandler handler) {
            return on(RunErrorKind.MAX_TURNS, handler);
        }

        public Builder modelRefusal(RunErrorHandler handler) {
            return on(RunErrorKind.MODEL_REFUSAL, handler);
        }

        public Builder invalidFinalOutput(RunErrorHandler handler) {
            return on(RunErrorKind.INVALID_FINAL_OUTPUT, handler);
        }

        /** The fallback used when no kind-specific handler is registered. */
        public Builder fallback(RunErrorHandler handler) {
            this.fallback = handler;
            return this;
        }

        public RunErrorHandlers build() {
            return new RunErrorHandlers(handlers, fallback);
        }
    }
}
