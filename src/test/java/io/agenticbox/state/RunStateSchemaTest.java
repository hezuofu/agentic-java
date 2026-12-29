package io.agenticbox.state;

import io.agenticbox.error.UserError;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RunStateSchemaTest {
    @Test void acceptsKnownVersionsAndRejectsMissingOrUnknownVersions() {
        assertDoesNotThrow(() -> RunStateSchema.requireSupported(RunStateSchema.CURRENT_SCHEMA_VERSION));
        assertDoesNotThrow(() -> RunStateSchema.requireSupported("1.0"));
        assertThrows(UserError.class, () -> RunStateSchema.requireSupported(null));
        assertThrows(UserError.class, () -> RunStateSchema.requireSupported(""));
        assertThrows(UserError.class, () -> RunStateSchema.requireSupported("99.0"));
    }
}
