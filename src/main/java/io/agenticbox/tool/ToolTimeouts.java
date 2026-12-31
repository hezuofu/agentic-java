package io.agenticbox.tool;

import io.agenticbox.error.ToolTimeoutException;
import java.util.Objects;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import com.fasterxml.jackson.databind.JsonNode;

/**
 * Bounded invocation of a single tool call, mirroring {@code invokeFunctionToolWithTimeout} in
 * {@code tool.ts}.
 *
 * <p>Lives here rather than in {@code Runner} because the timeout has to apply to direct calls
 * too, not only to calls the run loop makes: a caller that invokes a tool outside a run must get
 * the same deadline behaviour.</p>
 *
 * <p><b>JVM difference:</b> TypeScript races the invocation against a timer, so the tool keeps
 * running after the timeout and its result is discarded. A Java handler cannot be abandoned, so
 * the deadline is enforced by interrupting the calling thread; a handler that ignores interruption
 * still fails once it returns, but cannot be forcibly stopped. The same rule already governed the
 * run loop.</p>
 */
public final class ToolTimeouts {

    /** Mirrors {@code MAX_FUNCTION_TOOL_TIMEOUT_MS} in {@code tool.ts} (signed 32-bit millis). */
    public static final long MAX_FUNCTION_TOOL_TIMEOUT_MS = 2_147_483_647L;

    private static final ScheduledExecutorService TIMERS =
            new ScheduledThreadPoolExecutor(1, runnable -> {
                var thread = new Thread(runnable, "agentic-tool-timeout");
                thread.setDaemon(true);
                return thread;
            });

    static {
        ((ScheduledThreadPoolExecutor) TIMERS).setRemoveOnCancelPolicy(true);
    }

    /** A tool invocation that may throw. */
    @FunctionalInterface
    public interface Call {
        JsonNode run() throws Exception;
    }

    private ToolTimeouts() {}

    /**
     * Runs {@code call} under {@code timeoutMs}. A {@code null} deadline runs unbounded.
     *
     * @param toolName used for the error message and the thrown exception
     * @param timeoutMs positive deadline in milliseconds, or {@code null} for none
     * @param call the invocation
     * @param cancelled consulted before reporting a timeout: a cancelled run must surface as
     *     cancellation, not as a tool timeout
     * @throws ToolTimeoutException when the deadline expires
     */
    public static JsonNode call(String toolName, Long timeoutMs, Call call,
                                BooleanSupplier cancelled) throws Exception {
        Objects.requireNonNull(toolName, "toolName");
        Objects.requireNonNull(call, "call");
        if (timeoutMs == null) return call.run();
        if (timeoutMs <= 0) {
            throw new IllegalArgumentException(
                    "Function tool '" + toolName + "' timeoutMs must be greater than 0.");
        }
        if (timeoutMs > MAX_FUNCTION_TOOL_TIMEOUT_MS) {
            throw new IllegalArgumentException(
                    "Function tool '" + toolName + "' timeoutMs must be less than or equal to "
                            + MAX_FUNCTION_TOOL_TIMEOUT_MS + ".");
        }
        var caller = Thread.currentThread();
        var lock = new Object();
        var finished = new boolean[1];
        var timedOut = new AtomicBoolean();
        var timeout = TIMERS.schedule(() -> {
            synchronized (lock) {
                if (finished[0]) return;
                timedOut.set(true);
                caller.interrupt();
            }
        }, timeoutMs, TimeUnit.MILLISECONDS);
        JsonNode result;
        try {
            result = call.run();
        } catch (Exception failure) {
            synchronized (lock) {
                finished[0] = true;
                timeout.cancel(false);
            }
            if (timedOut.get() && !(cancelled != null && cancelled.getAsBoolean())) {
                Thread.interrupted();
                throw new ToolTimeoutException(toolName, timeoutMs);
            }
            throw failure;
        }
        synchronized (lock) {
            finished[0] = true;
            timeout.cancel(false);
            if (timedOut.get()) {
                Thread.interrupted();
                if (cancelled != null && cancelled.getAsBoolean()) {
                    throw new java.util.concurrent.CancellationException("Agent run interrupted");
                }
                throw new ToolTimeoutException(toolName, timeoutMs);
            }
        }
        return result;
    }
}
