package io.agenticbox.testing;

import static org.junit.jupiter.api.Assertions.*;

import java.util.concurrent.CancellationException;
import org.junit.jupiter.api.Test;

class ScriptedModelErrorTest {

    @Test
    void unexpectedModelCallException() {
        var error = new UnexpectedModelCallException(0, true);
        assertEquals(0, error.callIndex());
        assertTrue(error.streamed());
        assertEquals("ScriptedModel received unexpected streaming call #1; no scripted steps remain.",
                error.getMessage());
    }

    @Test
    void unconsumedModelStepsException() {
        assertEquals(3, new UnconsumedModelStepsException(3).remainingSteps());
        assertEquals("ScriptedModel has 1 unconsumed scripted step.",
                new UnconsumedModelStepsException(1).getMessage());
        assertEquals("ScriptedModel has 2 unconsumed scripted steps.",
                new UnconsumedModelStepsException(2).getMessage());
    }

    @Test
    void invalidScriptedModelStepException() {
        var error = new InvalidScriptedModelStepException(
                InvalidScriptedModelStepException.Reason.UNKNOWN_STEP_TYPE,
                "input is invalid", 4, null, "stream");
        assertEquals(InvalidScriptedModelStepException.Reason.UNKNOWN_STEP_TYPE, error.reason());
        assertEquals(4, error.inputIndex());
        assertNull(error.callIndex());
        assertEquals("stream", error.stepType());
    }

    @Test
    void scriptedModelRequestAbortedException() {
        var withoutIndex = new ScriptedModelRequestAbortedException();
        assertNull(withoutIndex.callIndex());
        assertInstanceOf(RuntimeException.class, withoutIndex);
        assertNotSame(CancellationException.class, withoutIndex.getClass());
        var withIndex = new ScriptedModelRequestAbortedException(2);
        assertEquals(2, withIndex.callIndex());
    }
}
