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

    @Test void comparesVersionsSoOlderStateCanBeReadTheOlderWay() {
        assertTrue(RunStateSchema.atLeast("1.18", "1.18"), "a version is at least itself");
        assertTrue(RunStateSchema.atLeast("1.27", "1.18"));
        assertFalse(RunStateSchema.atLeast("1.17", "1.18"),
                "a pre-ledger checkpoint has to have its completions inferred");
        assertFalse(RunStateSchema.atLeast("1.9", "1.18"),
                "1.9 predates 1.10 even though it compares larger as a string suffix");
        assertFalse(RunStateSchema.atLeast(null, "1.18"));
        assertFalse(RunStateSchema.atLeast("1.18", null));
    }
}
