package io.agenticbox.sandbox.manifest;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A reference restored from persisted data. It keeps the lookup metadata so a trusted manifest can be
 * matched against it, but it refuses to resolve: only a current reference carries the authority to
 * look a value up.
 */
public class PersistedEnvValueReference extends EnvValueReference {
    private final Map<String, Object> serialized;

    public PersistedEnvValueReference(Map<String, Object> serialized) {
        super(Boolean.TRUE.equals(serialized.get("ephemeral")),
            serialized.get("description") instanceof String text ? text : null);
        this.serialized = new LinkedHashMap<>(serialized);
    }

    @Override
    public String type() {
        Object type = serialized.get("type");
        return type instanceof String text ? text : "";
    }

    @Override
    public Map<String, Object> serialize() {
        return new LinkedHashMap<>(serialized);
    }

    Map<String, Object> record() {
        return new LinkedHashMap<>(serialized);
    }

    @Override
    public EnvValueReference init() {
        return new PersistedEnvValueReference(new LinkedHashMap<>(serialized));
    }

    @Override
    public String resolve() {
        throw new IllegalStateException(
            "Persisted environment value references require rebinding from a current trusted manifest "
                + "before resolution.");
    }
}
