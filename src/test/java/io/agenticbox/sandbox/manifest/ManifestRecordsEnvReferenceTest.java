package io.agenticbox.sandbox.manifest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** Manifest persistence must keep reference metadata and never a resolved secret. */
class ManifestRecordsEnvReferenceTest {

    private static final class SecretRef extends EnvValueReference {
        private final String secret;

        private SecretRef(String secret) {
            super(false, null);
            this.secret = secret;
        }

        @Override
        public String type() {
            return "secret_store";
        }

        @Override
        public Map<String, Object> serialize() {
            return Map.of("secret", secret);
        }

        @Override
        public String resolve() {
            return "value-of-" + secret;
        }
    }

    @AfterEach
    void clearRegistry() {
        EnvValueReferences.clear();
    }

    @Test
    void referencesArePersistedAsMetadataAndRestoredAsPersistedReferences() {
        EnvValueReferences.register(SecretRef.class, "secret_store",
            payload -> new SecretRef((String) payload.get("secret")));
        Manifest manifest = Manifest.builder()
            .root("/workspace")
            .environment(Map.of("API_KEY", new SecretRef("api-key")))
            .build();

        ManifestRecords.SerializedManifest serialized = ManifestRecords.serialize(manifest);
        Manifest restored = ManifestRecords.deserialize(serialized.record());

        Map<?, ?> item = (Map<?, ?>) serialized.record().get("environment");
        Map<?, ?> record = (Map<?, ?>) ((Map<?, ?>) item.get("API_KEY"));
        assertEquals("secret_store", record.get("type"));
        assertTrue(!record.containsKey("value"), record.toString());

        Environment env = restored.environment().get("API_KEY");
        assertInstanceOf(PersistedEnvValueReference.class, env);
        assertTrue(serialized.credentialPaths().isEmpty());
        assertThrows(IllegalStateException.class, env::resolve);
        assertEquals(List.of(), serialized.credentialPaths());
    }
}
