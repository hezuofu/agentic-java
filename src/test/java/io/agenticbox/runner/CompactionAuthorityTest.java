package io.agenticbox.runner;

import static io.agenticbox.Model.Response.call;
import static org.junit.jupiter.api.Assertions.*;

import io.agenticbox.Agent;
import io.agenticbox.CheckpointStore;
import io.agenticbox.Model;
import io.agenticbox.RequestUsage;
import io.agenticbox.Runner;
import io.agenticbox.memory.LegacySessionAdapter;
import io.agenticbox.memory.MemorySession;
import io.agenticbox.memory.OpenAIResponsesCompactionArgs;
import io.agenticbox.memory.OpenAIResponsesCompactionResult;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;

/**
 * The write a resumed run acknowledges keeps its compaction authority until that compaction settles,
 * so a crash in between resumes into the compaction instead of appending the turn a second time.
 */
class CompactionAuthorityTest {
    private static final Model.ToolSpec REVIEW =
            new Model.ToolSpec("review", "review", Agent.objectSchema());

    @Test
    void acknowledgedResumedWriteSettlesItsCompactionOnce() {
        var store = new MapStore();
        var session = new CompactionSession();
        var runner = runner(store);

        var paused = assertInstanceOf(Runner.Paused.class,
                runner.run("writer", List.of(Model.Item.user("start")),
                        Runner.Options.memorySession(session)));
        assertInstanceOf(Runner.Completed.class,
                runner.resume(paused.checkpoint(), true, LegacySessionAdapter.of(session), null, null));

        assertEquals(1, session.compactionCalls.size(), "the settled write compacts exactly once");
        assertTrue(store.entries.isEmpty(), "the settled turn spends its checkpoint");
    }

    @Test
    void crashDuringCompactionLeavesTheAuthorityOnDisk() {
        var store = new MapStore();
        var session = new CompactionSession();
        var runner = runner(store);

        var paused = assertInstanceOf(Runner.Paused.class,
                runner.run("writer", List.of(Model.Item.user("start")),
                        Runner.Options.memorySession(session)));
        session.failNextCompaction = true;
        assertThrows(RuntimeException.class,
                () -> runner.resume(paused.checkpoint(), true, LegacySessionAdapter.of(session), null, null));

        assertEquals(List.of(paused.checkpoint()), List.copyOf(store.entries.keySet()));
        assertTrue(store.entries.get(paused.checkpoint()).contains("\"phase\":\"compaction_pending\""),
                "the crash evidence names the compaction phase, not the settled append");

        var resumed = runner.resume(paused.checkpoint(), true, LegacySessionAdapter.of(session), null, null);
        var completed = assertInstanceOf(Runner.Completed.class, resumed);
        assertEquals("done", completed.finalOutput().asText());
        assertEquals(2, session.compactionCalls.size(),
                "the crashed attempt and the retry both reached the session, nothing else did");
        assertTrue(store.entries.isEmpty());
    }

    @Test
    void freshRunCompactsAfterItsWriteWithoutKeepingAuthority() {
        var store = new MapStore();
        var session = new CompactionSession();
        var runner = runner(store);
        var agent = Agent.builder("writer").model(request -> Model.Response.text("done")).build();
        var plain = new Runner(List.of(agent), null, null, new Runner.Retry(1, error -> false), null,
                new Runner.DurableApprovals("compaction-authority", store));

        assertInstanceOf(Runner.Completed.class,
                plain.run("writer", List.of(Model.Item.user("start")),
                        Runner.Options.memorySession(session)));

        assertEquals(1, session.compactionCalls.size());
        assertTrue(store.entries.isEmpty(), "a run that resumed from nothing keeps no authority");
    }

    private static Runner runner(CheckpointStore store) {
        var modelCalls = new AtomicInteger();
        var agent = Agent.builder("writer")
                .action(new Agent.Tool(REVIEW,
                        (context, arguments) -> Agent.json("ok"),
                        (context, arguments) -> true, null, null, null))
                .model(request -> modelCalls.incrementAndGet() == 1
                        ? Model.Response.of(call("call-1", "review", Agent.json(Map.of("value", 1))))
                        : Model.Response.text("done"))
                .build();
        return new Runner(List.of(agent), null, null, new Runner.Retry(1, error -> false), null,
                new Runner.DurableApprovals("compaction-authority", store));
    }

    /** A compaction-aware session that can fail one compaction, which is how a crash looks here. */
    private static final class CompactionSession extends MemorySession
            implements io.agenticbox.memory.Session.OpenAIResponsesCompactionAwareSession {
        private final List<OpenAIResponsesCompactionArgs> compactionCalls = new ArrayList<>();
        private boolean failNextCompaction;

        @Override
        public OpenAIResponsesCompactionResult runCompaction(OpenAIResponsesCompactionArgs args) {
            compactionCalls.add(args);
            if (failNextCompaction) {
                failNextCompaction = false;
                throw new IllegalStateException("compaction crashed");
            }
            return new OpenAIResponsesCompactionResult(new RequestUsage(
                    1, 1, 2, Map.of(), Map.of(), "compactions.create"));
        }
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
