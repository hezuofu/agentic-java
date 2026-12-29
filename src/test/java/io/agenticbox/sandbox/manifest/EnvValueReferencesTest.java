package io.agenticbox.sandbox.manifest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Environment value references: registration, serialization and rebind-only resolution. */
class EnvValueReferencesTest {

    /** Reference whose lookup metadata is a secret name. */
    private static final class SecretStoreReference extends EnvValueReference {
        private final String secretName;

        private SecretStoreReference(String secretName) {
            super(false, null);
            this.secretName = secretName;
        }

        @Override
        public String type() {
            return "secret_store";
        }

        @Override
        public Map<String, Object> serialize() {
            return Map.of("secret", secretName);
        }

        @Override
        public String resolve() {
            return "resolved-" + secretName;
        }
    }

    @AfterEach
    void clearRegistry() {
        EnvValueReferences.clear();
    }

    @Test
    void serializationAttachesTheType() {
        EnvValueReferences.register(SecretStoreReference.class, "secret_store",
            payload -> new SecretStoreReference((String) payload.get("secret")));

        Map<String, Object> record = EnvValueReferences.serialize(new SecretStoreReference("db-password"));

        assertEquals("secret_store", record.get("type"));
        assertEquals("db-password", record.get("secret"));
    }

    @Test
    void unregisteredReferencesCannotBeSerialized() {
        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> EnvValueReferences.serialize(new SecretStoreReference("db-password")));
        assertTrue(error.getMessage().contains("must be registered"), error.getMessage());
    }

    @Test
    void theReservedValueFieldIsRejected() {
        EnvValueReferences.register(BadReference.class, "bad", payload -> new BadReference());

        IllegalStateException error = assertThrows(IllegalStateException.class,
            () -> EnvValueReferences.serialize(new BadReference()));
        assertTrue(error.getMessage().contains("reserved \"value\" field"), error.getMessage());
    }

    @Test
    void parsingRebuildsTheRegisteredSubtype() {
        EnvValueReferences.register(SecretStoreReference.class, "secret_store",
            payload -> new SecretStoreReference((String) payload.get("secret")));

        EnvValueReference parsed = EnvValueReferences.parse(Map.of(
            "type", "secret_store", "secret", "api-key"));

        assertInstanceOf(SecretStoreReference.class, parsed);
        assertEquals("secret_store", parsed.type());
        assertEquals("resolved-api-key", parsed.resolve());
    }

    @Test
    void unknownTypesAreRejectedWithTheKnownOnes() {
        EnvValueReferences.register(SecretStoreReference.class, "secret_store",
            payload -> new SecretStoreReference("x"));

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> EnvValueReferences.parse(Map.of("type", "vault")));
        assertTrue(error.getMessage().contains("Unknown environment value reference type \"vault\""),
            error.getMessage());
        assertTrue(error.getMessage().contains("secret_store"), error.getMessage());
    }

    @Test
    void conflictingRegistrationsAreRejected() {
        EnvValueReferences.register(SecretStoreReference.class, "secret_store",
            payload -> new SecretStoreReference("x"));

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> EnvValueReferences.register(SecretStoreReference.class, "secret_store",
                payload -> new SecretStoreReference("y")));
        assertTrue(error.getMessage().contains("already registered"), error.getMessage());
    }

    @Test
    void unregisteringAllowsTheTypeToBeRegisteredAgain() {
        Runnable unregister = EnvValueReferences.register(SecretStoreReference.class, "secret_store",
            payload -> new SecretStoreReference("x"));
        unregister.run();

        assertThrows(IllegalArgumentException.class,
            () -> EnvValueReferences.parse(Map.of("type", "secret_store")));
        EnvValueReferences.register(SecretStoreReference.class, "secret_store",
            payload -> new SecretStoreReference("z"));
    }

    @Test
    void parsersMustReturnTheirOwnRegisteredClass() {
        EnvValueReferences.register(SecretStoreReference.class, "secret_store",
            payload -> new PersistedEnvValueReference(Map.of("type", "secret_store")));

        IllegalArgumentException error = assertThrows(IllegalArgumentException.class,
            () -> EnvValueReferences.parse(Map.of("type", "secret_store")));
        assertTrue(error.getMessage().contains("must return an instance of"), error.getMessage());
    }

    @Test
    void persistedReferencesKeepTheirRecordButRefuseToResolve() {
        PersistedEnvValueReference persisted = new PersistedEnvValueReference(
            Map.of("type", "secret_store", "secret", "api-key", "ephemeral", true));

        assertEquals("secret_store", persisted.type());
        assertTrue(persisted.ephemeral());
        assertEquals(Map.of("type", "secret_store", "secret", "api-key", "ephemeral", true),
            persisted.serialize());
        IllegalStateException error = assertThrows(IllegalStateException.class, persisted::resolve);
        assertTrue(error.getMessage().contains("rebinding from a current trusted manifest"),
            error.getMessage());
    }

    @Test
    void guardsSeparateReferencesFromPlainValues() {
        EnvValueReferences.register(SecretStoreReference.class, "secret_store",
            payload -> new SecretStoreReference("x"));

        assertTrue(EnvValueReferences.isReference(new SecretStoreReference("x")));
        assertFalse(EnvValueReferences.isReference(Environment.of("plain")));
        assertTrue(EnvValueReferences.isSerializedReference(Map.of("type", "secret_store")));
        assertFalse(EnvValueReferences.isSerializedReference(Map.of("type", "secret_store", "value", "x")));
        assertFalse(EnvValueReferences.isSerializedReference(Environment.of("plain")));
    }

    /** Reference that wrongly serializes the reserved field. */
    private static final class BadReference extends EnvValueReference {
        private BadReference() {
            super(false, null);
        }

        @Override
        public String type() {
            return "bad";
        }

        @Override
        public Map<String, Object> serialize() {
            return Map.of("value", "leaked");
        }

        @Override
        public String resolve() {
            return "bad";
        }
    }
}
