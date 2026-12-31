package io.agenticbox.runner;

import static io.agenticbox.Model.Response.call;
import static org.junit.jupiter.api.Assertions.*;

import io.agenticbox.Agent;
import io.agenticbox.CheckpointStore;
import io.agenticbox.HistoryTransaction;
import io.agenticbox.Model;
import io.agenticbox.RunException;
import io.agenticbox.Runner;
import io.agenticbox.Session;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * A resumed run re-checkpoints the prepared session write before it appends, and spends that
 * checkpoint once the append is acknowledged. A crash in between therefore leaves the prepared
 * write on disk, so the next resume reconciles it instead of retrying blind.
 */
class ResumedWriteCheckpointTest {
    private static final Model.ToolSpec REVIEW =
            new Model.ToolSpec("review", "review", Agent.objectSchema());

    @Test
    void failedAppendLeavesThePreparedWriteOnDisk() {
        var store = new MapStore();
        var durable = new Runner.DurableApprovals("write-checkpoint", store);
        var session = new FlakySession();
        var agent = writerAgent();
        var runner = runner(agent, durable);

        var paused = assertInstanceOf(Runner.Paused.class,
                runner.run("writer", List.of(Model.Item.user("start")), options(session)));

        session.failNextAppend = true;
        var failure = assertThrows(RunException.class,
                () -> runner.resume(paused.checkpoint(), true, session, null, null));
        assertEquals(RunException.Kind.SESSION_CONFLICT, failure.kind());
        assertTrue(session.getItems().isEmpty(), "the refused append wrote nothing");

        assertEquals(List.of(paused.checkpoint()), List.copyOf(store.entries.keySet()),
                "the unacknowledged write is checkpointed under the token it resumed from");
        assertTrue(store.entries.get(paused.checkpoint()).contains("\"phase\":\"prepared\""));
    }

    @Test
    void aResumeOfThatCheckpointReconcilesAndCompletes() {
        var store = new MapStore();
        var durable = new Runner.DurableApprovals("write-checkpoint", store);
        var session = new FlakySession();
        var agent = writerAgent();
        var runner = runner(agent, durable);

        var paused = assertInstanceOf(Runner.Paused.class,
                runner.run("writer", List.of(Model.Item.user("start")), options(session)));
        session.failNextAppend = true;
        assertThrows(RunException.class,
                () -> runner.resume(paused.checkpoint(), true, session, null, null));

        // The token still resolves: the retry resumes the checkpointed write, reconciles it against
        // the unchanged session, and finishes.
        var result = runner.resume(paused.checkpoint(), true, session, null, null);
        var completed = assertInstanceOf(Runner.Completed.class, result);
        assertEquals("done", completed.finalOutput().asText());
        assertFalse(session.getItems().isEmpty(), "the reconciled write reached the session");
        assertTrue(store.entries.isEmpty(), "the acknowledged write spends its checkpoint");
    }

    @Test
    void acknowledgedWriteSpendsTheCheckpointSoASecondResumeFails() {
        var store = new MapStore();
        var durable = new Runner.DurableApprovals("write-checkpoint", store);
        var session = new FlakySession();
        var agent = writerAgent();
        var runner = runner(agent, durable);

        var paused = assertInstanceOf(Runner.Paused.class,
                runner.run("writer", List.of(Model.Item.user("start")), options(session)));
        var result = runner.resume(paused.checkpoint(), true, session, null, null);
        assertInstanceOf(Runner.Completed.class, result);
        assertTrue(store.entries.isEmpty());

        var second = assertThrows(RunException.class,
                () -> runner.resume(paused.checkpoint(), true, session, null, null));
        assertEquals(RunException.Kind.CHECKPOINT, second.kind());
    }

    @Test
    void freshRunNeverCheckpointsItsWrite() {
        var store = new MapStore();
        var durable = new Runner.DurableApprovals("write-checkpoint", store);
        var session = new FlakySession();
        var runner = runner(plainAgent(), durable);

        var result = runner.run("writer", List.of(Model.Item.user("start")), options(session));
        assertInstanceOf(Runner.Completed.class, result);
        assertFalse(session.getItems().isEmpty());
        assertTrue(store.entries.isEmpty(), "a fresh run has no token to re-save under");
    }

    private static Runner runner(Agent agent, Runner.DurableApprovals durable) {
        return new Runner(List.of(agent), null, null, new Runner.Retry(1, error -> false), null, durable);
    }

    private static Runner.Options options(Session session) {
        return new Runner.Options(10, session, null, null);
    }

    /** One approval-gated tool call, then a text answer — enough to produce a resumed write. */
    private static Agent writerAgent() {
        var modelCalls = new AtomicInteger();
        return Agent.builder("writer")
                .action(new Agent.Tool(REVIEW,
                        (context, arguments) -> Agent.json("ok"),
                        (context, arguments) -> true, null, null, null))
                .model(request -> modelCalls.incrementAndGet() == 1
                        ? Model.Response.of(call("call-1", "review", Agent.json(Map.of("value", 1))))
                        : Model.Response.text("done"))
                .build();
    }

    private static Agent plainAgent() {
        return Agent.builder("writer").model(request -> Model.Response.text("done")).build();
    }

    /** Counts appends and can refuse one, which is how a concurrent writer surfaces here. */
    private static final class FlakySession implements Session {
        private final Session.Memory delegate = new Session.Memory();
        private boolean failNextAppend;
        private final AtomicInteger appends = new AtomicInteger();

        @Override public String id() { return delegate.id(); }
        @Override public Snapshot snapshot() { return delegate.snapshot(); }

        @Override public boolean append(long expectedRevision, List<Model.Item> items) {
            appends.incrementAndGet();
            if (failNextAppend) {
                failNextAppend = false;
                return false;
            }
            return delegate.append(expectedRevision, items);
        }

        @Override public Model.Item prepareHistoryItemForModelInput(Model.Item item) {
            return delegate.prepareHistoryItemForModelInput(item);
        }

        @Override public List<Model.Item> prepareHistoryItemsForPersistenceComparison(List<Model.Item> items) {
            return delegate.prepareHistoryItemsForPersistenceComparison(items);
        }

        @Override public List<Model.Item> getItems() { return delegate.getItems(); }
    }

    private static final class MapStore implements CheckpointStore {
        private final Map<String, String> entries = new HashMap<>();

        @Override public synchronized void save(String token, String json) {
            if (entries.putIfAbsent(token, json) != null) {
                throw new IllegalStateException("Checkpoint already exists");
            }
        }

        @Override public synchronized String take(String token) { return entries.remove(token); }
    }
}



