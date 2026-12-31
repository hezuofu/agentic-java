package io.agenticbox.tool;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import io.agenticbox.Cancellation;
import io.agenticbox.Runner;
import org.junit.jupiter.api.Test;

/** Mirrors the optional ToolCallDetails fields in tool.ts. */
class ToolCallDetailsTest {

    @Test
    void theTwoArgShapeLeavesSignalAndParentConfigUnset() {
        ToolCallDetails details = new ToolCallDetails(null, "resume-token");
        assertEquals("resume-token", details.resumeState());
        assertNull(details.signal());
        assertNull(details.parentRunConfig());
    }

    @Test
    void decoratorsKeepTheExistingValues() {
        Cancellation cancellation = new Cancellation();
        Runner.Options options = Runner.Options.defaults();

        ToolCallDetails details = ToolCallDetails.NONE
            .withSignal(cancellation)
            .withParentRunConfig(options)
            .withResumeState("token");

        assertSame(cancellation, details.signal());
        assertSame(options, details.parentRunConfig());
        assertEquals("token", details.resumeState());
        assertNull(details.toolCall());
    }
}
