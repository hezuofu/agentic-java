package io.agenticbox.model;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Model;
import io.agenticbox.error.UserError;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Default model provider slot parity. */
class DefaultModelProviderTest {

    @AfterEach
    void reset() {
        DefaultModelProvider.clearDefaultModelProvider();
    }

    @Test
    void readingWithoutAProviderFailsWithTheTypeScriptMessage() {
        assertFalse(DefaultModelProvider.hasDefaultModelProvider());
        UserError error = assertThrows(UserError.class,
                DefaultModelProvider::getDefaultModelProvider);
        assertEquals(DefaultModelProvider.NOT_CONFIGURED_MESSAGE, error.getMessage());
    }

    @Test
    void theLastInstalledProviderWins() {
        Model.Provider first = name -> null;
        Model.Provider second = name -> null;
        DefaultModelProvider.setDefaultModelProvider(first);
        assertSame(first, DefaultModelProvider.getDefaultModelProvider());

        DefaultModelProvider.setDefaultModelProvider(second);
        assertSame(second, DefaultModelProvider.getDefaultModelProvider());
        assertTrue(DefaultModelProvider.hasDefaultModelProvider());
    }

    @Test
    void installingNothingIsRejected() {
        assertThrows(IllegalArgumentException.class,
                () -> DefaultModelProvider.setDefaultModelProvider(null));
    }
}

