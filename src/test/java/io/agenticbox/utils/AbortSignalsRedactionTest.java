package io.agenticbox.utils;

import static org.junit.jupiter.api.Assertions.*;

import io.agenticbox.error.ModelBehaviorException;
import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.Test;

class AbortSignalsRedactionTest {

    @Test
    void isAbortErrorRecognizesCancellation() {
        assertTrue(AbortSignals.isAbortError(new CancellationException("Agent run cancelled")));
        assertFalse(AbortSignals.isAbortError(new IllegalStateException("nope")));
        assertFalse(AbortSignals.isAbortError(null));
    }

    @Test
    void isAbortErrorRecognizesNamedAbortError() {
        assertTrue(AbortSignals.isAbortError(new AbortError()));
    }

    /** A stand-in for a JS {@code AbortError} whose class simple name matches. */
    static class AbortError extends RuntimeException {}

    @Test
    void siblingCancellationIsNotAnAbortError() {
        var sibling = AbortSignals.createSiblingCancellationError();
        assertFalse(AbortSignals.isAbortError(sibling));
        assertTrue(AbortSignals.isSiblingCancellationSignal(sibling));
        assertFalse(AbortSignals.isSiblingCancellationSignal(new RuntimeException()));
        assertEquals("Cancelled because a sibling task failed.", sibling.getMessage());
    }

    @Test
    void redactedFinalOutputError() {
        var redacted = FinalOutputRedaction.createRedactedFinalOutputError();
        assertInstanceOf(ModelBehaviorException.class, redacted);
        assertTrue(FinalOutputRedaction.isDataRedactedError(redacted));
        assertFalse(FinalOutputRedaction.isDataRedactedError(new RuntimeException()));
        assertEquals(FinalOutputRedaction.REDACTED_FINAL_OUTPUT_ERROR_MESSAGE, redacted.getMessage());
    }

    @Test
    void processFinalOutputWithRedaction() {
        assertEquals("ok", FinalOutputRedaction.processFinalOutputWithRedaction(() -> "ok", true));

        var original = new RuntimeException("leak");
        var kept = assertThrows(RuntimeException.class, () ->
                FinalOutputRedaction.processFinalOutputWithRedaction(() -> {
                    throw original;
                }, false));
        assertSame(original, kept);

        var hidden = assertThrows(ModelBehaviorException.class, () ->
                FinalOutputRedaction.processFinalOutputWithRedaction(() -> {
                    throw original;
                }, true));
        assertTrue(FinalOutputRedaction.isDataRedactedError(hidden));
    }
}
