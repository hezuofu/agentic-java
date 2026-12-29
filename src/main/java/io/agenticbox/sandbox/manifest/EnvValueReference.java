package io.agenticbox.sandbox.manifest;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * A JSON-serializable reference to a runtime sandbox environment value. Mirrors
 * {@code EnvValueReference} in manifest.ts.
 *
 * <p>A subclass serializes only non-secret lookup metadata and must be registered in every process
 * that reconstructs manifests before parsing JSON. Treating the persisted record as lookup metadata
 * rather than authority is the point: a restored {@link PersistedEnvValueReference} refuses to
 * resolve until it is rebound from a current trusted manifest.
 */
public abstract class EnvValueReference extends Environment {

    protected EnvValueReference(boolean ephemeral, String description) {
        super("", null, ephemeral, description);
    }

    /** Stable reference type written to the record, e.g. {@code "secret_store"}. */
    public abstract String type();

    /** Lookup metadata. Must not include the reserved {@code value} field. */
    public abstract Map<String, Object> serialize();

    /** Resolves the current value; persisted references cannot. */
    @Override
    public abstract String resolve();

    /** Returns a fresh record with {@code type} attached. */
    public Map<String, Object> toRecord() {
        return EnvValueReferences.serialize(this);
    }

    /** Rebuilds an equivalent reference from persisted data. */
    public EnvValueReference init() {
        return EnvValueReferences.parse(toRecord());
    }

    @Override
    public boolean hasResolver() {
        return true;
    }

    static Map<String, Object> copyRecord(Map<String, Object> record) {
        return new LinkedHashMap<>(record);
    }
}
