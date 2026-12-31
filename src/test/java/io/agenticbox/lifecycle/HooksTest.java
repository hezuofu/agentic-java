package io.agenticbox.lifecycle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.utils.InMemoryEventEmitter;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Consumer;
import org.junit.jupiter.api.Test;

/** Ports {@code AgentHooks}/{@code RunHooks} and the emitter they delegate to. */
class HooksTest {

    @Test
    void agentHooksDispatchNamedEventsWithArgs() {
        AgentHooks hooks = new AgentHooks();
        List<Object[]> seen = new ArrayList<>();
        hooks.onAgentStart(seen::add);
        assertTrue(hooks.emitAgentStart("ctx", "agent"));
        assertEquals(1, seen.size());
        assertEquals("ctx", seen.get(0)[0]);
        assertEquals("agent", seen.get(0)[1]);
    }

    @Test
    void emissionWithoutListenersReportsFalse() {
        assertFalse(new AgentHooks().emitAgentEnd("ctx", "out"));
    }

    @Test
    void everyHookNameIsWired() {
        for (String name : List.of(
                AgentHookEvents.AGENT_START,
                AgentHookEvents.AGENT_END,
                AgentHookEvents.AGENT_HANDOFF,
                AgentHookEvents.AGENT_TOOL_START,
                AgentHookEvents.AGENT_TOOL_END)) {
            assertTrue(AgentHookEvents.isAgentHookEvent(name));
            assertTrue(RunHookEvents.isRunHookEvent(name));
        }
        assertFalse(AgentHookEvents.isAgentHookEvent("other"));
    }

    @Test
    void onceListenersFireOnlyOnce() {
        RunHooks hooks = new RunHooks();
        AtomicInteger calls = new AtomicInteger();
        hooks.once(RunHookEvents.AGENT_HANDOFF, args -> calls.incrementAndGet());
        assertTrue(hooks.emitAgentHandoff("ctx", "from", "to"));
        assertFalse(hooks.emitAgentHandoff("ctx", "from", "to"));
        assertEquals(1, calls.get());
    }

    @Test
    void offRemovesAListener() {
        AgentHooks hooks = new AgentHooks();
        AtomicInteger calls = new AtomicInteger();
        Consumer<Object[]> listener = args -> calls.incrementAndGet();
        hooks.onAgentToolStart(listener);
        hooks.off(AgentHookEvents.AGENT_TOOL_START, listener);
        assertFalse(hooks.emitAgentToolStart("ctx", "tool", "call-1"));
        assertEquals(0, calls.get());
    }

    @Test
    void emitterCountsListenersAndClearsThem() {
        InMemoryEventEmitter emitter = new InMemoryEventEmitter();
        Consumer<Object[]> listener = args -> { };
        emitter.on("a", listener);
        emitter.once("a", listener);
        emitter.on("b", listener);
        assertEquals(2, emitter.listenerCount("a"));
        assertEquals(1, emitter.listenerCount("b"));
        emitter.removeAllListeners();
        assertEquals(0, emitter.listenerCount("a"));
        assertEquals(0, emitter.listenerCount("b"));
    }

    @Test
    void listenersRunInRegistrationOrder() {
        RunHooks hooks = new RunHooks();
        List<String> order = new ArrayList<>();
        hooks.onAgentToolEnd(args -> order.add("first"));
        hooks.onAgentToolEnd(args -> order.add("second"));
        assertTrue(hooks.emitAgentToolEnd("ctx", "agent", "tool", "result", "call"));
        assertEquals(List.of("first", "second"), order);
    }

    @Test
    void runHooksExposeTheirOwnEmitter() {
        InMemoryEventEmitter emitter = new InMemoryEventEmitter();
        RunHooks hooks = new RunHooks(emitter);
        hooks.onAgentEnd(args -> { });
        assertEquals(1, emitter.listenerCount(RunHookEvents.AGENT_END));
    }
}
