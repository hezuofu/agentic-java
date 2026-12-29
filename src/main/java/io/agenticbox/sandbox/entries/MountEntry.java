package io.agenticbox.sandbox.entries;

import java.util.Map;

/**
 * A generic (non-typed) mount. Mirrors {@code Mount} in entries/types.ts.
 * Provider-specific credential fields are carried in {@code fields} for
 * credential-boundary validation.
 */
public record MountEntry(
        EntryCommon common,
        String source,
        String mountPath,
        Boolean readOnly,
        MountStrategy mountStrategy,
        String provider,
        Map<String, Object> config,
        Map<String, Object> fields) implements Entry {

    public MountEntry {
        config = config == null ? Map.of() : Map.copyOf(config);
        fields = fields == null ? Map.of() : Map.copyOf(fields);
    }

    @Override
    public String type() {
        return "mount";
    }

    public Object field(String name) {
        return fields.get(name);
    }
}
