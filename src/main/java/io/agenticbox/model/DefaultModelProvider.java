package io.agenticbox.model;

import io.agenticbox.Model;
import io.agenticbox.error.UserError;

/**
 * The process-wide default model provider. Mirrors {@code setDefaultModelProvider} and
 * {@code getDefaultModelProvider} from {@code src/providers.ts}.
 *
 * <p>TypeScript keeps a module-level {@code DEFAULT_PROVIDER}; Java keeps the same single slot so a
 * runner can be built without naming a provider explicitly. Reading the slot before anything is set
 * fails with the TypeScript message rather than returning null, so a missing configuration surfaces
 * where the model would first be used.</p>
 */
public final class DefaultModelProvider {

    /** The message used when no default provider was configured. */
    public static final String NOT_CONFIGURED_MESSAGE =
            "No default model provider set. Make sure to set a provider using "
                    + "setDefaultModelProvider before calling getDefaultModelProvider or pass an "
                    + "explicit provider.";

    private static volatile Model.Provider provider;

    private DefaultModelProvider() {
    }

    /** Installs the default provider. */
    public static void setDefaultModelProvider(Model.Provider value) {
        if (value == null) {
            throw new IllegalArgumentException("default model provider must not be null");
        }
        provider = value;
    }

    /** Returns the default provider, failing when none was installed. */
    public static Model.Provider getDefaultModelProvider() {
        Model.Provider current = provider;
        if (current == null) {
            throw new UserError(NOT_CONFIGURED_MESSAGE);
        }
        return current;
    }

    /** Whether a default provider is installed. */
    public static boolean hasDefaultModelProvider() {
        return provider != null;
    }

    /** Clears the default provider (test support; the TypeScript module has no counterpart). */
    public static void clearDefaultModelProvider() {
        provider = null;
    }
}

