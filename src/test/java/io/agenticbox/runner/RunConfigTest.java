package io.agenticbox.runner;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import org.junit.jupiter.api.Test;

/** Ports {@code ToolExecutionConfig} and {@code ToolNameCollisionPolicy} from {@code runner/runConfig.ts}. */
class RunConfigTest {

    @Test
    void defaultConfigStartsEveryCallAndSkipsPreApprovalGuardrails() {
        assertNull(ToolExecutionConfig.DEFAULT.maxFunctionToolConcurrency());
        assertTrue(!ToolExecutionConfig.DEFAULT.preApprovalInputGuardrails());
    }

    @Test
    void concurrencyAndPreApprovalCanBeCombined() {
        ToolExecutionConfig config = ToolExecutionConfig.withMaxConcurrency(4)
                .withPreApprovalInputGuardrails(true);
        assertEquals(4, config.maxFunctionToolConcurrency());
        assertTrue(config.preApprovalInputGuardrails());
        assertTrue(ToolExecutionConfig.preApprovalGuardrails().preApprovalInputGuardrails());
        assertThrows(IllegalArgumentException.class, () -> new ToolExecutionConfig(0, false));
    }

    @Test
    void collisionPolicyDefaultsToWarn() {
        assertEquals(ToolNameCollisionPolicy.WARN, ToolNameCollisionPolicy.validate(null));
        assertEquals(ToolNameCollisionPolicy.WARN, ToolNameCollisionPolicy.DEFAULT);
    }

    @Test
    void collisionPolicyAcceptsBothWireValues() {
        assertEquals(ToolNameCollisionPolicy.ERROR, ToolNameCollisionPolicy.validate("error"));
        assertEquals(ToolNameCollisionPolicy.WARN, ToolNameCollisionPolicy.validate("warn"));
        assertEquals("error", ToolNameCollisionPolicy.ERROR.toString());
        assertEquals("warn", ToolNameCollisionPolicy.WARN.wireValue());
    }

    @Test
    void unknownCollisionPolicyIsRejected() {
        UserError error = assertThrows(UserError.class, () -> ToolNameCollisionPolicy.validate("ignore"));
        assertEquals("toolNameCollisionPolicy must be either \"warn\" or \"error\".", error.getMessage());
    }
}
