package io.agenticbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.memory.MemorySession;
import io.agenticbox.memory.OpenAIResponsesCompactionArgs;
import io.agenticbox.memory.OpenAIResponsesCompactionResult;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class RunnerMemorySessionTest {

    @Test
    void persistsAndReplaysThroughTypeScriptShapedSession() {
        var session = new MemorySession();
        var histories = new ArrayList<List<Model.Item>>();
        var model = new Model() {
            @Override
            public Response respond(Request request) {
                histories.add(request.history());
                return Response.text("reply-" + histories.size());
            }
        };
        var agent = Agent.builder("assistant").model(model).build();
        var runner = new Runner(List.of(agent));

        var first = runner.run("assistant", List.of(Model.Item.user("one")), session);
        var second = runner.run("assistant", List.of(Model.Item.user("two")), session);

        assertTrue(first instanceof Runner.Completed);
        assertTrue(second instanceof Runner.Completed);
        assertEquals(1, histories.get(0).size());
        assertEquals(3, histories.get(1).size());
        assertEquals("one", histories.get(1).get(0).data().asText());
        assertEquals("two", histories.get(1).get(2).data().asText());
        assertEquals(4, session.getItems().size());
        assertEquals("reply-2", ((Runner.Completed) second).finalOutput().asText());
    }

    @Test
    void preparesStoredItemsForModelInputWithoutRewritingSession() {
        var stored = Model.Item.assistant(Agent.json("provider-item"));
        var session = new MemorySession("session", List.of(stored)) {
            @Override
            public Model.Item prepareHistoryItemForModelInput(Model.Item item) {
                return item.kind() == Model.Kind.ASSISTANT
                        ? Model.Item.system("prepared")
                        : item;
            }
        };
        var seen = new ArrayList<Model.Item>();
        var model = new Model() {
            @Override
            public Response respond(Request request) {
                seen.addAll(request.history());
                return Response.text("done");
            }
        };
        var agent = Agent.builder("assistant").model(model).build();

        new Runner(List.of(agent)).run("assistant", List.of(Model.Item.user("next")), session);

        assertEquals("prepared", seen.get(0).data().asText());
        assertEquals(Model.Kind.SYSTEM, seen.get(0).kind());
        assertEquals("provider-item", session.getItems().get(0).data().asText());
    }

    @Test
    void runsCompactionAfterPersistenceAndAccountsForItsRequestUsage() {
        var session = new CompactingMemorySession();
        var response = new Model.Response(
                List.of(Model.Item.assistant(Agent.json("done"))),
                new Model.Usage(1, 2, 3), "response-42", null, null, null);
        var agent = Agent.builder("assistant")
                .settings(io.agenticbox.model.ModelSettings.builder().store(false).build())
                .model(request -> response)
                .build();

        var completed = assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("assistant", List.of(Model.Item.user("hello")),
                        Runner.Options.memorySession(session)));

        assertEquals(1, session.compactionCalls.size());
        var args = session.compactionCalls.get(0);
        assertEquals("response-42", args.responseId());
        assertEquals(false, args.store());
        assertNull(args.compactionMode());
        assertEquals(2, completed.usage().requests());
        assertEquals(9, completed.usage().inputTokens());
        assertEquals(14, completed.usage().outputTokens());
        assertEquals(23, completed.usage().totalTokens());
        assertEquals(2, completed.usage().requestUsageEntries().size());
        assertEquals("compactions.create",
                completed.usage().requestUsageEntries().get(1).endpoint());
    }

    @Test
    void omitsCompactionArgsWhenResponseAndStoreWereNotConfigured() {
        var session = new CompactingMemorySession();
        var agent = Agent.builder("assistant")
                .settings(io.agenticbox.model.ModelSettings.builder().build())
                .model(request -> Model.Response.text("done"))
                .build();

        assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("assistant", List.of(Model.Item.user("hello")),
                        Runner.Options.memorySession(session)));

        assertEquals(1, session.compactionCalls.size());
        assertNull(session.compactionCalls.get(0));
    }

    @Test
    void passesRunContextToContextAwareCompactionSession() {
        var session = new ContextCompactingMemorySession();
        var agent = Agent.builder("assistant")
                .model(request -> Model.Response.text("done"))
                .build();

        assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("assistant", List.of(Model.Item.user("hello")),
                        Runner.Options.memorySession(session)));

        assertEquals(1, session.contextCalls.size());
        assertEquals("assistant", session.contextCalls.get(0).agent());
    }

    @Test
    void suppliesSuccessfulModelExchangeToOwnershipAwareCompaction() {
        var session = new OwnershipCompactingMemorySession();
        var response = new Model.Response(
                List.of(Model.Item.assistant(Agent.json("done"))),
                new Model.Usage(1, 2, 3), "response-7", null, null, null);
        var agent = Agent.builder("assistant").model(request -> response).build();

        assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("assistant", List.of(Model.Item.user("hello")),
                        Runner.Options.memorySession(session)));

        assertEquals(1, session.exchangeCalls.size());
        var call = session.exchangeCalls.get(0);
        assertNull(call.ownership());
        assertEquals("response-7", call.exchange().responseId());
        assertEquals(1, call.exchange().items().size());
        assertEquals("hello", call.exchange().items().get(0).data().asText());
    }

    private static class CompactingMemorySession extends MemorySession
            implements io.agenticbox.memory.Session.OpenAIResponsesCompactionAwareSession {
        private final List<OpenAIResponsesCompactionArgs> compactionCalls = new ArrayList<>();

        @Override
        public OpenAIResponsesCompactionResult runCompaction(OpenAIResponsesCompactionArgs args) {
            compactionCalls.add(args);
            return new OpenAIResponsesCompactionResult(new RequestUsage(
                    7, 11, 18, Map.of(), Map.of(), "compactions.create"));
        }
    }

    private static final class ContextCompactingMemorySession extends CompactingMemorySession
            implements io.agenticbox.memory.Session.RunContextAwareSession<Agent.Context> {
        private final List<Agent.Context> contextCalls = new ArrayList<>();

        @Override
        public boolean acceptsRunContext() {
            return true;
        }

        @Override
        public List<Model.Item> getItems(int limit, Agent.Context runContext) {
            return getItems(limit);
        }

        @Override
        public void addItems(List<Model.Item> items, Agent.Context runContext) {
            addItems(items);
        }

        @Override
        public java.util.Optional<Model.Item> popItem(Agent.Context runContext) {
            return popItem();
        }

        @Override
        public void clearSession(Agent.Context runContext) {
            clearSession();
        }

        @Override
        public OpenAIResponsesCompactionResult runCompaction(
                OpenAIResponsesCompactionArgs args, Agent.Context runContext) {
            contextCalls.add(runContext);
            return null;
        }
    }

    @Test
    void usesLiveOwnershipReceiptForPersistenceAndCompaction() {
        var receipt = new Object();
        var session = new OwnershipCompactingMemorySession(receipt);
        var agent = Agent.builder("assistant").model(request -> Model.Response.text("done")).build();

        assertInstanceOf(Runner.Completed.class,
                new Runner(List.of(agent)).run("assistant", List.of(Model.Item.user("hello")),
                        Runner.Options.memorySession(session)));

        assertEquals(1, session.ownershipWrites.size());
        assertSame(receipt, session.ownershipWrites.get(0));
        assertEquals(1, session.exchangeCalls.size());
        assertSame(receipt, session.exchangeCalls.get(0).ownership());
    }

    private static final class OwnershipCompactingMemorySession extends CompactingMemorySession
            implements io.agenticbox.memory.Session.OpenAIResponsesCompactionOwnershipAwareSession {
        private final Object receipt;
        private final List<ExchangeCall> exchangeCalls = new ArrayList<>();
        private final List<Object> ownershipWrites = new ArrayList<>();

        private OwnershipCompactingMemorySession() {
            this(null);
        }

        private OwnershipCompactingMemorySession(Object receipt) {
            this.receipt = receipt;
        }

        @Override
        public io.agenticbox.memory.Session.OpenAIResponsesCompactionOwnershipAwareSession.CompactionSnapshot getItemsWithCompactionOwnership(
                Agent.Context runContext) {
            return new io.agenticbox.memory.Session.OpenAIResponsesCompactionOwnershipAwareSession.CompactionSnapshot(getItems(), receipt);
        }

        @Override
        public void addItemsWithCompactionOwnership(
                List<Model.Item> items, Object ownership, Agent.Context runContext) {
            ownershipWrites.add(ownership);
            addItems(items);
        }

        @Override
        public OpenAIResponsesCompactionResult runCompaction(
                OpenAIResponsesCompactionArgs args,
                Agent.Context runContext,
                Object ownership,
                io.agenticbox.memory.OpenAIResponsesCompactionModelExchange modelExchange) {
            exchangeCalls.add(new ExchangeCall(runContext, ownership, modelExchange));
            return null;
        }
    }

    private record ExchangeCall(
            Agent.Context context,
            Object ownership,
            io.agenticbox.memory.OpenAIResponsesCompactionModelExchange exchange) {
    }
}
