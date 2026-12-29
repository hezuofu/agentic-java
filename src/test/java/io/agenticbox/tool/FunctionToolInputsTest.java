package io.agenticbox.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Agent;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Function-tool input preparation, mirroring prepareFunctionToolInput in tool.ts. */
class FunctionToolInputsTest {

    @AfterEach
    void clear() {
        FunctionToolInputs.clear();
    }

    private static Agent.Handler handler() {
        return (context, arguments) -> arguments;
    }

    @Test
    void unregisteredHandlersAreNotPrepared() {
        assertNull(FunctionToolInputs.prepare(handler(), ApprovalPolicies.NEVER, "{}"));
    }

    @Test
    void preparedInputCarriesTheRegistrationMetadata() {
        Agent.Handler handler = handler();
        Object token = new Object();
        FunctionToolInputs.register(handler, input -> "parsed:" + input, token,
            FunctionToolInputs.ValidationMode.STANDARD);

        FunctionToolInputs.PreparedInput prepared =
            FunctionToolInputs.prepare(handler, ApprovalPolicies.NEVER, "abc");

        assertNotNull(prepared);
        assertEquals(false, prepared.consumed());
        assertEquals("abc", prepared.input());
        assertSame(token, prepared.token());
        assertEquals(FunctionToolInputs.ValidationMode.STANDARD, prepared.validationMode());
        assertTrue(prepared.result().success());
        assertEquals("parsed:abc", prepared.result().value());
        assertNull(prepared.disposition());
    }

    @Test
    void validationFailuresBecomeAnInvalidInputDisposition() {
        Agent.Handler handler = handler();
        IllegalStateException boom = new IllegalStateException("bad arguments");
        FunctionToolInputs.register(handler, input -> {
            throw boom;
        }, new Object(), FunctionToolInputs.ValidationMode.STANDARD);

        FunctionToolInputs.PreparedInput prepared =
            FunctionToolInputs.prepare(handler, ApprovalPolicies.NEVER, "{}");

        assertFalse(prepared.result().success());
        assertSame(boom, prepared.result().error());
        assertNotNull(prepared.disposition());
        assertFalse(prepared.disposition().redacted());
    }

    @Test
    void dynamicApprovalsGetASnapshotOfTheParsedValue() {
        Agent.Handler handler = handler();
        FunctionToolInputs.register(handler, input -> Agent.json(java.util.Map.of("a", 1)),
            new Object(), FunctionToolInputs.ValidationMode.OTHER);
        Agent.ApprovalPolicy dynamic = (context, arguments) -> true;

        FunctionToolInputs.PreparedInput prepared =
            FunctionToolInputs.prepare(handler, dynamic, "{}");

        assertTrue(prepared.result().success());
        assertTrue(prepared.result().value() instanceof com.fasterxml.jackson.databind.JsonNode);
        assertEquals(1, ((com.fasterxml.jackson.databind.JsonNode) prepared.result().value())
            .get("a").asInt());
    }

    @Test
    void unregisteringStopsPreparation() {
        Agent.Handler handler = handler();
        Runnable unregister = FunctionToolInputs.register(handler, input -> input, new Object(),
            FunctionToolInputs.ValidationMode.STANDARD);
        unregister.run();
        assertNull(FunctionToolInputs.prepare(handler, ApprovalPolicies.NEVER, "{}"));
    }

    @Test
    void registeringTwiceReplacesAndTheOldHandleKeepsTheNewRegistration() {
        Agent.Handler handler = handler();
        FunctionToolInputs.register(handler, input -> "first", new Object(),
            FunctionToolInputs.ValidationMode.STANDARD);
        Runnable second = FunctionToolInputs.register(handler, input -> "second", new Object(),
            FunctionToolInputs.ValidationMode.STANDARD);

        assertEquals("second",
            FunctionToolInputs.prepare(handler, ApprovalPolicies.NEVER, "x").result().value());
        second.run();
        assertNull(FunctionToolInputs.prepare(handler, ApprovalPolicies.NEVER, "x"));
    }

    @Test
    void preparedInputTravelsWithACopiedDetailsObject() {
        Object source = new Object();
        Object target = new Object();
        FunctionToolInputs.PreparedInput prepared =
            new FunctionToolInputs.PreparedInput(false, "{}", new Object(),
                FunctionToolInputs.ValidationMode.STANDARD, null,
                FunctionToolInputs.ParseResult.ok(null));

        FunctionToolInputs.setPrepared(source, prepared);
        FunctionToolInputs.copyPrepared(source, target);

        assertSame(prepared, FunctionToolInputs.getPrepared(target));
        assertNull(FunctionToolInputs.getPrepared(new Object()));
    }

    @Test
    void onlyObjectsCountAsInspectableArguments() {
        assertTrue(FunctionToolInputs.hasInspectableArguments(Agent.json(java.util.Map.of("a", 1))));
        assertFalse(FunctionToolInputs.hasInspectableArguments(Agent.json(java.util.List.of(1))));
        assertFalse(FunctionToolInputs.hasInspectableArguments(null));
        assertFalse(FunctionToolInputs.hasInspectableArguments(Agent.json("text")));
    }

    @Test
    void staticPoliciesAreNotDynamic() {
        assertFalse(FunctionToolInputs.hasDynamicApprovalPolicy(ApprovalPolicies.ALWAYS));
        assertFalse(FunctionToolInputs.hasDynamicApprovalPolicy(ApprovalPolicies.NEVER));
        assertTrue(FunctionToolInputs.hasDynamicApprovalPolicy((context, arguments) -> false));
        assertTrue(FunctionToolInputs.hasDynamicApprovalPolicy(null));
    }

    @Test
    void registrationRequiresBothSides() {
        assertThrows(IllegalArgumentException.class,
            () -> FunctionToolInputs.register(null, input -> input, new Object(),
                FunctionToolInputs.ValidationMode.STANDARD));
        assertThrows(IllegalArgumentException.class,
            () -> FunctionToolInputs.register(handler(), null, new Object(),
                FunctionToolInputs.ValidationMode.STANDARD));
    }

    @Test
    void theParserRunsOnEveryPreparationAndKeepsItsToken() {
        Agent.Handler handler = handler();
        AtomicInteger calls = new AtomicInteger();
        Object token = new Object();
        FunctionToolInputs.register(handler, input -> {
            calls.incrementAndGet();
            return input;
        }, token, FunctionToolInputs.ValidationMode.STANDARD);

        FunctionToolInputs.PreparedInput first =
            FunctionToolInputs.prepare(handler, ApprovalPolicies.NEVER, "a");
        FunctionToolInputs.PreparedInput second =
            FunctionToolInputs.prepare(handler, ApprovalPolicies.NEVER, "b");

        assertEquals(2, calls.get());
        assertSame(token, first.token());
        assertSame(token, second.token());
    }
}
