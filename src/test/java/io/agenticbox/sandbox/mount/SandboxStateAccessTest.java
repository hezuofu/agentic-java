package io.agenticbox.sandbox.mount;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.error.SandboxProviderError;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Unsafe marking, generation counters and exclusive access, mirroring mountSecurity.ts. */
class SandboxStateAccessTest {

    private final Object state = new Object();

    @AfterEach
    void forgetState() {
        SandboxStateAccess.forget(state);
    }

    @Test
    void identityDecidesUnsafeFlags() {
        SandboxStateAccess.markUnsafe(state);

        assertTrue(SandboxStateAccess.isUnsafe(state));
        assertFalse(SandboxStateAccess.isUnsafe(new Object()), "a look-alike state must stay clean");
    }

    @Test
    void unusableStatesAreRefusedWithTheProviderErrorMessage() {
        SandboxStateAccess.markUnsafe(state);

        SandboxProviderError error = assertThrows(SandboxProviderError.class,
            () -> SandboxStateAccess.assertUsable(state));

        assertEquals("Sandbox session is unavailable because a privileged manifest transition "
            + "failed after provider side effects may have started.", error.getMessage());
        assertEquals("manifest transition", error.details().get("operation"));
    }

    @Test
    void mutationsBumpTheGenerationOnBothSides() throws Exception {
        assertEquals(0L, SandboxStateAccess.captureGeneration(state));

        long inside = SandboxStateAccess
            .withExclusiveManifestMutation(state, () -> CompletableFuture.completedFuture(
                SandboxStateAccess.generation(state)))
            .get();

        assertEquals(1L, inside, "generation is bumped before the operation");
        assertEquals(2L, SandboxStateAccess.generation(state), "and again afterwards");
        assertEquals(2L, SandboxStateAccess.captureGeneration(state));
        assertEquals(0, SandboxStateAccess.pendingMutations(state));
    }

    @Test
    void failedMutationsStillBumpTheGenerationAndSettleThePendingCount() {
        CompletableFuture<Object> failed = SandboxStateAccess.withExclusiveManifestMutation(state,
            () -> CompletableFuture.failedFuture(new IllegalStateException("boom")));

        ExecutionException thrown = assertThrows(ExecutionException.class, failed::get);
        assertTrue(thrown.getCause() instanceof IllegalStateException);
        assertEquals(2L, SandboxStateAccess.generation(state));
        assertEquals(0, SandboxStateAccess.pendingMutations(state));
    }

    @Test
    void readingDuringAMutationIsRefused() {
        CompletableFuture<Object> inFlight = SandboxStateAccess.withExclusiveManifestMutation(state,
            () -> new CompletableFuture<>());

        UserError capture = assertThrows(UserError.class,
            () -> SandboxStateAccess.captureGeneration(state));
        assertEquals("Sandbox state cannot be inspected while a manifest mutation is in progress.",
            capture.getMessage());

        long generation = SandboxStateAccess.generation(state);
        UserError stale = assertThrows(UserError.class,
            () -> SandboxStateAccess.assertGenerationUnchanged(state, generation));
        assertEquals("Sandbox manifest changed while session state was being inspected.",
            stale.getMessage());

        inFlight.complete(null);
    }

    @Test
    void unchangedGenerationPassesAfterTheMutationFinishes() throws Exception {
        long captured = SandboxStateAccess.captureGeneration(state);

        SandboxStateAccess.withExclusiveManifestMutation(state,
            () -> CompletableFuture.completedFuture(null)).get();

        assertThrows(UserError.class,
            () -> SandboxStateAccess.assertGenerationUnchanged(state, captured));
        SandboxStateAccess.assertGenerationUnchanged(state, SandboxStateAccess.captureGeneration(state));
    }

    @Test
    void exclusiveBlocksRunInQueueOrder() throws Exception {
        List<String> order = new ArrayList<>();
        CompletableFuture<String> gate = new CompletableFuture<>();
        CompletableFuture<String> first = SandboxStateAccess.withExclusiveStateInspection(state,
            () -> {
                order.add("first");
                return gate;
            });
        CompletableFuture<String> second = SandboxStateAccess.withExclusiveStateInspection(state,
            () -> {
                order.add("second");
                return CompletableFuture.completedFuture("second");
            });

        assertFalse(second.isDone(), "the second block must wait for the first to release");
        assertEquals(List.of("first"), order);

        gate.complete("first");

        assertEquals("first", first.get());
        assertEquals("second", second.get());
        assertEquals(List.of("first", "second"), order);
    }

    @Test
    void unsafeStatesRefuseExclusiveAccess() {
        SandboxStateAccess.markUnsafe(state);

        assertThrows(SandboxProviderError.class,
            () -> SandboxStateAccess.withExclusiveStateInspection(state,
                () -> CompletableFuture.completedFuture(null)));
    }

    @Test
    void forgetClearsEverySideTable() {
        SandboxStateAccess.markUnsafe(state);

        SandboxStateAccess.forget(state);

        assertFalse(SandboxStateAccess.isUnsafe(state));
        assertEquals(0L, SandboxStateAccess.generation(state));
        SandboxStateAccess.assertUsable(state);
    }

    @Test
    void nullStatesAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> SandboxStateAccess.isUnsafe(null));
        assertThrows(IllegalArgumentException.class,
            () -> SandboxStateAccess.withExclusiveStateInspection(null,
                () -> CompletableFuture.completedFuture(null)));
    }
}
