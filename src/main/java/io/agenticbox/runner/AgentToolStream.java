package io.agenticbox.runner;

import io.agenticbox.Agent;
import io.agenticbox.Cancellation;
import io.agenticbox.Model;
import io.agenticbox.Runner;
import io.agenticbox.error.UserError;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.WeakHashMap;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Agent-tool event streaming: the Java counterpart of the reference's
 * {@code src/runner/agentToolStream.ts}.
 *
 * <p>An agent exposed as a tool ({@link Agent#asTool}) can observe the events its nested run
 * produces, either through a single {@code onStream} callback or through per-event handlers
 * registered with {@code on(name, handler)} (where {@code "*"} observes every event). The nested
 * run is flipped to streaming mode only when an observer exists, so tools without observers keep
 * the plain non-streaming path.</p>
 *
 * <p>Pending events are bounded by {@link #DEFAULT_MAX_PENDING_EVENTS} unless the tool overrides
 * it; a {@code null} budget means unlimited. When the producer outruns its observers past the
 * budget the nested run is aborted with an {@link OverflowException}, which the runner reports as
 * a tool error to the calling agent.</p>
 *
 * <p>TypeScript's nested agent tool starts a second {@link Runner} whose
 * {@code StreamedRunResult} is drained by {@code drainAgentToolStream}. The JVM runner executes a
 * nested agent tool as a frame on the same run stack instead, so the same contract lives in
 * {@link Dispatcher}: events published while the nested frame is active are handed to the
 * observers on a worker thread, the backlog budget is enforced before each enqueue (overflow
 * aborts the frame), and {@link Dispatcher#drain()} waits for the observers before the nested
 * result is committed to the parent.</p>
 */
public final class AgentToolStream {
    /** Default backlog budget for a streaming agent tool, matching the reference default. */
    public static final int DEFAULT_MAX_PENDING_EVENTS = 1024;

    /** Event-name wildcard matching every event type, as in the reference's {@code "*"}. */
    public static final String WILDCARD = "*";

    /** Queue terminator; identity-compared so no event can be mistaken for it. */
    private static final Object END = new Object();

    private AgentToolStream() {}

    /**
     * Payload handed to a streaming agent tool's observers, mirroring the reference's
     * {@code AgentToolStreamEvent}: the produced event, the nested agent, and the tool call that
     * invoked it ({@code null} when the event was not produced through a model tool call).
     */
    public record Event(Runner.Event event, Agent agent, Model.Item toolCall) {
        public Event {
            Objects.requireNonNull(event, "event");
            Objects.requireNonNull(agent, "agent");
        }
    }

    /**
     * Observes one event of a nested agent-tool run. Handler failures are swallowed, mirroring
     * the reference's {@code Promise.allSettled}: an observer can never fail the run.
     */
    @FunctionalInterface
    public interface Handler {
        void accept(Event event) throws Exception;
    }

    /**
     * Backlog budget descriptor, mirroring the reference's {@code AgentToolStreamBuffer}. The
     * {@link #overflow()} action aborts the producer's controller and throws an
     * {@link OverflowException}.
     */
    public interface Buffer {
        int maxPendingEvents();
        OverflowException overflow();
    }

    /** Raised into a nested run when its observers fall behind the backlog budget. */
    public static final class OverflowException extends UserError {
        public OverflowException(String message) { super(message); }
    }

    private static final Map<Object, Buffer> RUNNER_BUFFERS =
            Collections.synchronizedMap(new WeakHashMap<>());

    /** Associates a backlog buffer with a runner object, as the reference's WeakMap does. */
    public static void setAgentToolStreamBuffer(Object runner, Buffer buffer) {
        Objects.requireNonNull(runner, "runner");
        if (buffer == null) RUNNER_BUFFERS.remove(runner);
        else RUNNER_BUFFERS.put(runner, buffer);
    }

    /** The buffer associated with a runner object, or {@code null} when none is registered. */
    public static Buffer getAgentToolStreamBuffer(Object runner) {
        return runner == null ? null : RUNNER_BUFFERS.get(runner);
    }

    /** Creates the bounded backlog budget for one streaming nested run. */
    public static Buffer createAgentToolStreamBuffer(int maxPendingEvents, Cancellation controller) {
        Objects.requireNonNull(controller, "controller");
        return new Buffer() {
            @Override public int maxPendingEvents() { return maxPendingEvents; }

            @Override public OverflowException overflow() {
                var error = new OverflowException(overflowMessage(maxPendingEvents));
                controller.cancel();
                throw error;
            }
        };
    }

    private static String overflowMessage(int maxPendingEvents) {
        return "Agent tool stream backlog exceeded onStreamMaxPendingEvents=" + maxPendingEvents
                + ". Use faster handlers, increase the limit, or set it to null.";
    }

    /**
     * Observer registry scoped to one agent-tool instance. Registration only (no removal), as in
     * the reference: {@code onStream} from {@link Agent.AsToolOptions} plus handlers added with
     * {@code on(name, handler)}, keyed by event type or {@link #WILDCARD}.
     */
    public static final class Observers {
        private final Handler onStream;
        private final Integer maxPendingEvents;
        private final Map<String, List<Handler>> byEvent = new LinkedHashMap<>();

        public Observers(Handler onStream, Integer maxPendingEvents) {
            this.onStream = onStream;
            this.maxPendingEvents = maxPendingEvents;
        }

        /** The legacy single-callback observer, or {@code null}. */
        public Handler onStream() { return onStream; }

        /** The backlog budget; {@code null} means unlimited. */
        public Integer maxPendingEvents() { return maxPendingEvents; }

        /** Registers an additional observer for one event type (or {@link #WILDCARD}). */
        public void on(String eventName, Handler handler) {
            Objects.requireNonNull(eventName, "eventName");
            Objects.requireNonNull(handler, "handler");
            synchronized (byEvent) {
                byEvent.computeIfAbsent(eventName, key -> new ArrayList<>()).add(handler);
            }
        }

        /** True when at least one observer is registered, which flips the nested run to streaming. */
        public boolean isStreaming() {
            synchronized (byEvent) {
                return onStream != null || !byEvent.isEmpty();
            }
        }

        /** Handlers for one event type in dispatch order: {@code onStream}, specific, wildcard. */
        public List<Handler> handlersFor(String eventType) {
            var handlers = new ArrayList<Handler>();
            if (onStream != null) handlers.add(onStream);
            synchronized (byEvent) {
                var specific = byEvent.get(eventType);
                if (specific != null) handlers.addAll(specific);
                var wildcard = byEvent.get(WILDCARD);
                if (wildcard != null) handlers.addAll(wildcard);
            }
            return handlers;
        }
    }

    /**
     * Delivery machinery for one streaming nested agent-tool frame.
     *
     * <p>The producer (the run thread while the frame is active) enqueues {@link Runner.Event}s;
     * a dedicated worker hands each event to its handlers. Handlers of one event run concurrently
     * on a daemon pool, matching the reference's parallel {@code Promise.allSettled}, and their
     * failures are swallowed. Events are delivered strictly in production order, one event fully
     * settled before the next is dispatched.</p>
     */
    public static final class Dispatcher {
        private final Agent agent;
        private final Model.Item toolCall;
        private final Observers observers;
        private final Cancellation parentCancellation;
        private final Cancellation controller = new Cancellation();
        private final Integer maxPendingEvents;
        private final BlockingQueue<Object> queue = new LinkedBlockingQueue<>();
        private final AtomicInteger pending = new AtomicInteger();
        private final AtomicBoolean processing = new AtomicBoolean();
        private final Object drainLock = new Object();
        private final ExecutorService handlerExecutor;
        private final Thread worker;
        private volatile boolean closed;

        private Dispatcher(Agent agent, Model.Item toolCall, Observers observers,
                           Cancellation parentCancellation) {
            this.agent = Objects.requireNonNull(agent, "agent");
            this.toolCall = toolCall;
            this.observers = Objects.requireNonNull(observers, "observers");
            this.parentCancellation = Objects.requireNonNull(parentCancellation, "parentCancellation");
            this.maxPendingEvents = observers.maxPendingEvents();
            this.handlerExecutor = Executors.newCachedThreadPool(runnable -> {
                var thread = new Thread(runnable, "agentic-agent-tool-observer");
                thread.setDaemon(true);
                return thread;
            });
            this.worker = new Thread(this::runWorker, "agentic-agent-tool-stream");
            this.worker.setDaemon(true);
            this.worker.start();
        }

        /** Opens the dispatcher for the nested frame of one streaming agent-tool call. */
        public static Dispatcher open(Agent agent, Model.Item toolCall, Observers observers,
                                      Cancellation parentCancellation) {
            return new Dispatcher(agent, toolCall, observers, parentCancellation);
        }

        /**
         * Publishes an event produced while the frame is active. When the backlog budget is
         * exhausted the nested run is aborted and an {@link OverflowException} is thrown into the
         * producer, exactly as {@code _addItem} calls {@code overflow()} in the reference.
         */
        public void publish(Runner.Event event) {
            if (closed) return;
            if (maxPendingEvents != null) {
                while (true) {
                    int current = pending.get();
                    if (current >= maxPendingEvents) {
                        controller.cancel();
                        throw new OverflowException(overflowMessage(maxPendingEvents));
                    }
                    if (pending.compareAndSet(current, current + 1)) break;
                }
            } else {
                pending.incrementAndGet();
            }
            queue.add(event);
        }

        private void runWorker() {
            try {
                while (!closed) {
                    Object item = queue.take();
                    if (item == END) return;
                    processing.set(true);
                    pending.decrementAndGet();
                    try {
                        dispatch((Runner.Event) item);
                    } finally {
                        processing.set(false);
                        synchronized (drainLock) {
                            drainLock.notifyAll();
                        }
                    }
                }
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }

        private void dispatch(Runner.Event event) {
            var handlers = observers.handlersFor(event.type().name());
            if (handlers.isEmpty()) return;
            var payload = new Event(event, agent, toolCall);
            var tasks = new ArrayList<CompletableFuture<Void>>(handlers.size());
            for (var handler : handlers) {
                try {
                    tasks.add(CompletableFuture.runAsync(() -> {
                        try {
                            handler.accept(payload);
                        } catch (Throwable ignored) {
                            // allSettled: observer failures never fail the run.
                        }
                    }, handlerExecutor));
                } catch (RejectedExecutionException closedDuringDispatch) {
                    if (!closed) throw closedDuringDispatch;
                    return;
                }
            }
            for (var task : tasks) {
                while (!task.isDone()) {
                    if (stopped()) return;
                    try {
                        task.get(10, TimeUnit.MILLISECONDS);
                    } catch (TimeoutException ignored) {
                        // Keep polling so an abort stops waiting for a blocked observer.
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        return;
                    } catch (ExecutionException ignored) {
                        // Observer tasks swallow their own failures.
                    }
                }
            }
        }

        private boolean stopped() {
            return controller.isCancelled() || parentCancellation.isCancelled()
                    || Thread.currentThread().isInterrupted();
        }

        /**
         * Waits until every queued event has been dispatched and its handlers have settled, then
         * releases the worker. A cancelled run or aborted controller stops waiting for a blocked
         * observer, mirroring the reference drain's abort handling.
         */
        public void drain() {
            synchronized (drainLock) {
                while (pending.get() > 0 || processing.get()) {
                    if (stopped()) {
                        abort();
                        return;
                    }
                    try {
                        drainLock.wait(10);
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        abort();
                        return;
                    }
                }
            }
            close();
        }

        /** Releases the worker after the queue drained; already dispatched handlers may finish. */
        public void close() {
            if (closed) return;
            closed = true;
            queue.add(END);
            handlerExecutor.shutdown();
        }

        /** Aborts this nested run's stream: stops waiting for observers and interrupts them. */
        public void abort() {
            if (!closed) {
                closed = true;
                queue.add(END);
            }
            controller.cancel();
            worker.interrupt();
            handlerExecutor.shutdownNow();
        }
    }
}
