package io.agenticbox;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.guardrail.Guardrails;
import java.io.IOException;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.jupiter.api.Test;

class GuardrailsConcurrencyTest {

    @Test
    void inputBatchDrainsSiblingAfterOneGuardrailFails() {
        var siblingRan = new AtomicBoolean();
        var definitions = List.of(
                Guardrails.defineInput("failing", data -> {
                    throw new IOException("check failed");
                }, false),
                Guardrails.defineInput("sibling", data -> {
                    siblingRan.set(true);
                    return Guardrails.FunctionOutput.allow();
                }, false));
        var data = inputData();

        assertThrows(IOException.class, () -> Guardrails.runInput(definitions, data, null));
        assertTrue(siblingRan.get(), "sibling guardrail must be allowed to settle");
    }

    @Test
    void outputBatchStartsAllGuardrailsConcurrently() {
        var bothEntered = new CountDownLatch(2);
        var definitions = List.of(
                Guardrails.defineOutput("first", data -> {
                    awaitBoth(bothEntered);
                    return Guardrails.FunctionOutput.allow();
                }),
                Guardrails.defineOutput("second", data -> {
                    awaitBoth(bothEntered);
                    return Guardrails.FunctionOutput.allow();
                }));
        var agent = Agent.builder("writer").build();
        var data = new Guardrails.OutputData(
                new Agent.Context("run", "writer", null, new Cancellation()),
                agent, Agent.json("done"), null);

        assertDoesNotThrow(() -> Guardrails.runOutput(definitions, data, null));
    }

    private static Guardrails.InputData inputData() {
        var agent = Agent.builder("writer").build();
        return new Guardrails.InputData(
                new Agent.Context("run", "writer", null, new Cancellation()),
                agent, Agent.json("start"));
    }

    private static void awaitBoth(CountDownLatch latch) throws InterruptedException {
        latch.countDown();
        if (!latch.await(5, TimeUnit.SECONDS)) {
            throw new IllegalStateException("guardrails did not run concurrently");
        }
    }
}
