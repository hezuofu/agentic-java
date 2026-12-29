package io.agenticbox.sandbox.manifest;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * Registry for {@link EnvValueReference} subtypes. Mirrors {@code registerEnvValueReference},
 * {@code serializeEnvValueReference}, {@code parseEnvValueReference} and the {@code is*} guards.
 *
 * <p>Conflicting registrations fail instead of silently replacing the active parser: a parser that
 * changed under a live manifest could reinterpret already-persisted lookup metadata.
 */
public final class EnvValueReferences {
    private record Registration(Class<? extends EnvValueReference> referenceClass,
                                Function<Map<String, Object>, EnvValueReference> parser) {
    }

    private static final Map<String, Registration> REGISTRY = new LinkedHashMap<>();

    private EnvValueReferences() {
    }

    /**
     * Registers one reference subtype and returns an unregister callback for test isolation.
     *
     * @throws IllegalArgumentException when the class has no non-empty static type or the type is
     *                                  already registered
     */
    public static synchronized Runnable register(Class<? extends EnvValueReference> referenceClass,
                                                  String type,
                                                  Function<Map<String, Object>, EnvValueReference> parser) {
        if (type == null || type.isBlank()) {
            throw new IllegalArgumentException("EnvValueReference type must be a non-empty string.");
        }
        Registration existing = REGISTRY.get(type);
        if (existing != null) {
            throw new IllegalArgumentException(
                "Environment value reference type \"" + type + "\" is already registered by "
                    + existing.referenceClass().getName() + ".");
        }
        Registration registration = new Registration(referenceClass, parser);
        REGISTRY.put(type, registration);
        return () -> {
            synchronized (EnvValueReferences.class) {
                if (REGISTRY.get(type) == registration) {
                    REGISTRY.remove(type);
                }
            }
        };
    }

    /** Serializes a reference to its record, rejecting unregistered classes and reserved keys. */
    public static synchronized Map<String, Object> serialize(EnvValueReference reference) {
        if (reference instanceof PersistedEnvValueReference persisted) {
            return persisted.record();
        }
        Registration registration = REGISTRY.get(reference.type());
        if (registration == null || reference.getClass() != registration.referenceClass()) {
            throw new IllegalStateException(
                reference.getClass().getSimpleName()
                    + " must be registered with its own static type before serialization.");
        }
        Map<String, Object> serialized = reference.serialize();
        if (serialized == null) {
            throw new IllegalStateException(
                reference.getClass().getSimpleName() + ".serialize() must return a record.");
        }
        if (serialized.containsKey("value")) {
            throw new IllegalStateException(
                reference.getClass().getSimpleName()
                    + ".serialize() must not return the reserved \"value\" field.");
        }
        Map<String, Object> record = new LinkedHashMap<>(serialized);
        record.put("type", reference.type());
        return record;
    }

    /** Reconstructs a reference from its record, refusing unknown types. */
    public static synchronized EnvValueReference parse(Map<String, Object> record) {
        if (record == null || !(record.get("type") instanceof String type)) {
            throw new IllegalArgumentException(
                "Environment value reference record requires a string \"type\".");
        }
        Registration registration = REGISTRY.get(type);
        if (registration == null) {
            String knownTypes = String.join(", ",
                new TreeMap<>(REGISTRY).keySet());
            throw new IllegalArgumentException(
                "Unknown environment value reference type \"" + type + "\". Registered types: "
                    + (knownTypes.isEmpty() ? "<none>" : knownTypes) + ".");
        }
        Map<String, Object> payload = new LinkedHashMap<>(record);
        payload.remove("type");
        EnvValueReference reference = registration.parser().apply(payload);
        if (reference == null
            || reference.getClass() != registration.referenceClass()
            || !type.equals(reference.type())) {
            throw new IllegalArgumentException(
                "Parser for environment value reference type \"" + type
                    + "\" must return an instance of " + registration.referenceClass().getName() + ".");
        }
        return reference;
    }

    public static boolean isReference(Environment value) {
        return value instanceof EnvValueReference;
    }

    /** A record that looks like a reference: a string {@code type} and no {@code value} key. */
    public static boolean isSerializedReference(Object value) {
        if (!(value instanceof Map<?, ?> record)) {
            return false;
        }
        return record.get("type") instanceof String && !record.containsKey("value");
    }

    /** Test and lifecycle helper: drops every registration. */
    public static synchronized void clear() {
        REGISTRY.clear();
    }

    static List<String> registeredTypes() {
        return List.copyOf(REGISTRY.keySet());
    }
}
