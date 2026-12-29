package io.agenticbox.sandbox.manifest;

import java.util.function.Supplier;

/**
 * A sandbox environment value with an optional resolver. Mirrors {@code Environment}
 * in manifest.ts. A resolver-backed value must not be serialized into persisted
 * session state.
 */
public class Environment {
    private final String value;
    private final Supplier<String> resolver;
    private final boolean ephemeral;
    private final String description;

    public Environment(String value, Supplier<String> resolver, boolean ephemeral, String description) {
        this.value = value == null ? "" : value;
        this.resolver = resolver;
        this.ephemeral = ephemeral;
        this.description = description;
    }

    public static Environment of(String value) {
        return new Environment(value, null, false, null);
    }

    public static Environment ephemeral(String value) {
        return new Environment(value, null, true, null);
    }

    public static Environment resolved(Supplier<String> resolver) {
        return new Environment("", resolver, false, null);
    }

    public String value() {
        return value;
    }

    public boolean hasResolver() {
        return resolver != null;
    }

    public boolean ephemeral() {
        return ephemeral;
    }

    public String description() {
        return description;
    }

    /** Resolves the environment value; throws when a resolver returns a non-string. */
    public String resolve() {
        if (resolver == null) {
            return value;
        }
        String resolved = resolver.get();
        if (resolved == null) {
            throw new IllegalStateException("Environment resolvers must return a string.");
        }
        return resolved;
    }
}
