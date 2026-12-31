package io.agenticbox;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.atomic.AtomicReference;

/**
 * A running agent run whose events can be consumed as they are produced, mirroring
 * {@code StreamedRunResult} in the reference runner.
 *
 * <p>The reference returns an object that is both {@code AsyncIterable<RunStreamEvent>} and a
 * promise for the final result. Java has neither async iteration nor promises, so this class runs
 * the same {@link Runner#run(String, List, Runner.Options)} on a daemon worker thread and:
 * <ul>
 *   <li>implements {@link Iterable} of {@link Runner.Event} through a blocking queue, so a caller
 *       consumes events with a plain for-each or an {@link Iterator};</li>
 *   <li>exposes {@link #await()} as the awaited final result, and {@link #result()} for polling.</li>
 * </ul>
 *
 * <p>Events arrive in production order and the iteration ends exactly once, after the run has
 * finished. If the run throws, iteration ends the same way and {@link #await()} rethrows the same
 * exception, so a caller never silently loses a failure.
 */
public final class StreamedRunResult implements Iterable<Runner.Event> {

    /** Queue terminator; identity-compared so a null-field event can never be mistaken for it. */
    private static final Object END = new Object();

    private final BlockingQueue<Object> queue = new LinkedBlockingQueue<>();
    private final AtomicReference<Runner.Result> result = new AtomicReference<>();
    private final AtomicReference<Throwable> failure = new AtomicReference<>();
    private final Thread worker;
    private final Cancellation cancellation;

    private StreamedRunResult(Runner runner, String agent, List<Model.Item> input,
                              Runner.Options options) {
        Runner.Options supplied = options == null ? Runner.Options.defaults() : options;
        this.cancellation = supplied.cancellation();
        Runner.Options streaming = new Runner.Options(supplied.maxTurns(), supplied.session(),
                supplied.cancellation(), event -> {
                    queue.add(event);
                    if (supplied.stream() != null) supplied.stream().accept(event);
                }, supplied.sessionInput(), supplied.previousResponseId(), supplied.conversationId(),
                supplied.toolExecution(), supplied.toolNotFoundBehavior(), supplied.toolNameCollisionPolicy(),
                supplied.reasoningItemIdPolicy(), supplied.errorHandlers());
        this.worker = new Thread(() -> {
            try {
                result.set(runner.run(agent, input, streaming));
            } catch (Exception | Error error) {
                failure.set(error);
            } finally {
                queue.add(END);
            }
        }, "agentic-streamed-run");
        this.worker.setDaemon(true);
        this.worker.start();
    }

    /** Starts a streaming run whose input is a single user message. */
    public static StreamedRunResult start(Runner runner, String agent, String input) {
        return start(runner, agent, List.of(Model.Item.user(input)), Runner.Options.defaults());
    }

    /** Starts a streaming run with explicit input items and options. */
    public static StreamedRunResult start(Runner runner, String agent, List<Model.Item> input,
                                          Runner.Options options) {
        if (runner == null) {
            throw new IllegalArgumentException("runner must not be null");
        }
        return new StreamedRunResult(runner, agent,
                input == null ? List.of() : List.copyOf(input), options);
    }

    /**
     * Events as they are produced. The iterator blocks in {@link Iterator#hasNext()} until the next
     * event or the end of the run; an interrupting thread ends iteration with an
     * {@link IllegalStateException} and keeps the interrupt flag set.
     */
    @Override
    public Iterator<Runner.Event> iterator() {
        return new Iterator<>() {
            private Runner.Event next;
            private boolean finished;

            @Override
            public boolean hasNext() {
                if (next != null) {
                    return true;
                }
                if (finished) {
                    return false;
                }
                while (true) {
                    try {
                        Object item = queue.take();
                        if (item == END) {
                            finished = true;
                            queue.add(END);
                            return false;
                        }
                        next = (Runner.Event) item;
                        return true;
                    } catch (InterruptedException interrupted) {
                        Thread.currentThread().interrupt();
                        finished = true;
                        throw new IllegalStateException(
                                "Interrupted while awaiting streamed run events", interrupted);
                    }
                }
            }

            @Override
            public Runner.Event next() {
                if (!hasNext()) {
                    throw new NoSuchElementException("streamed run has finished");
                }
                Runner.Event event = next;
                next = null;
                return event;
            }
        };
    }

    /** Collects every event, blocking until the run finishes. */
    public List<Runner.Event> events() {
        List<Runner.Event> collected = new ArrayList<>();
        for (Runner.Event event : this) {
            collected.add(event);
        }
        return collected;
    }

    /**
     * Waits for the run to finish and returns its result, rethrowing whatever the run threw.
     *
     * @throws Exception the run's failure, unchanged
     */
    public Runner.Result await() throws Exception {
        worker.join();
        Throwable error = failure.get();
        if (error instanceof Exception exception) throw exception;
        if (error instanceof Error fatal) throw fatal;
        return result.get();
    }

    /** The result once the run has finished, otherwise {@code null}. */
    public Runner.Result result() {
        return result.get();
    }

    /** {@code true} once the worker has finished, whether it succeeded or failed. */
    public boolean isDone() {
        return !worker.isAlive();
    }

    /** The run's cancellation handle, for callers that want to stop a streaming run. */
    public Cancellation cancellation() {
        return cancellation;
    }
}
