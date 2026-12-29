package io.agenticbox.sandbox.shared;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.manifest.Environment;
import io.agenticbox.sandbox.manifest.Manifest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Environment materialization and persistence rules. */
class SandboxEnvironmentTest {

    private static Manifest manifest(Map<String, Environment> environment) {
        return Manifest.builder().root("/workspace").environment(environment).build();
    }

    @Test
    void staticMaterializationUsesDeclaredValues() {
        Manifest manifest = manifest(Map.of(
            "STATIC", Environment.of("static-value"),
            "DYNAMIC", Environment.resolved(() -> "resolved-value")));

        Map<String, String> materialized = SandboxEnvironment.materializeStaticEnvironment(manifest);

        assertEquals("static-value", materialized.get("STATIC"));
        assertEquals("", materialized.get("DYNAMIC"), "static materialization must not resolve");
    }

    @Test
    void materializationResolvesOnTopOfBase() {
        Manifest manifest = manifest(Map.of("TOKEN", Environment.resolved(() -> "fresh")));

        Map<String, String> materialized =
            SandboxEnvironment.materializeEnvironment(manifest, Map.of("KEEP", "kept"));

        assertEquals("kept", materialized.get("KEEP"));
        assertEquals("fresh", materialized.get("TOKEN"));
    }

    @Test
    void runtimeEditsSurviveAStaticRemergeWhileManifestValuesWin() {
        Manifest previous = manifest(Map.of(
            "A", Environment.of("old-a"),
            "B", Environment.of("b")));
        Manifest next = manifest(Map.of(
            "A", Environment.of("new-a"),
            "B", Environment.of("b")));
        Map<String, String> current = new LinkedHashMap<>(Map.of("A", "edited-a", "B", "b", "X", "extra"));

        Map<String, String> merged =
            SandboxEnvironment.mergeStaticMaterializedEnvironment(previous, next, current);

        assertEquals("new-a", merged.get("A"), "a manifest change wins over the runtime edit");
        assertEquals("extra", merged.get("X"), "an unrelated runtime edit is kept");
    }

    @Test
    void serializationKeepsDeclaredValuesAndMarksEphemeralAndResolverEntries() {
        Manifest manifest = manifest(Map.of(
            "STATIC", Environment.of("value"),
            "SECRET", Environment.ephemeral("ephemeral-value"),
            "DYNAMIC", Environment.resolved(() -> "resolved-value")));

        Map<String, Object> serialized = SandboxEnvironment.serializeManifestEnvironment(manifest);

        assertEquals("value", ((Map<?, ?>) serialized.get("STATIC")).get("value"));
        assertEquals(true, ((Map<?, ?>) serialized.get("SECRET")).get("ephemeral"));
        assertEquals("", ((Map<?, ?>) serialized.get("DYNAMIC")).get("value"),
            "a resolver-backed value must not write its resolved text into persisted state");
        assertEquals(true, ((Map<?, ?>) serialized.get("DYNAMIC")).get("resolver"));
    }

    @Test
    void persistenceSkipsEphemeralAndUnknownKeys() {
        Manifest manifest = manifest(Map.of(
            "STATIC", Environment.of("value"),
            "SECRET", Environment.ephemeral("ephemeral")));
        Map<String, String> runtime = Map.of("STATIC", "value", "SECRET", "ephemeral", "STRAY", "x");

        Map<String, String> persisted =
            SandboxEnvironment.serializeRuntimeEnvironmentForPersistence(manifest, runtime);

        assertEquals(Map.of("STATIC", "value"), persisted);
        assertFalse(persisted.containsKey("SECRET"));
        assertFalse(persisted.containsKey("STRAY"));
    }

    @Test
    void persistenceUsesTheManifestValueForStaticEntries() {
        Manifest manifest = manifest(Map.of("STATIC", Environment.of("declared")));

        Map<String, String> persisted = SandboxEnvironment.serializeRuntimeEnvironmentForPersistence(
            manifest, Map.of("STATIC", "runtime-tampered"));

        assertEquals("declared", persisted.get("STATIC"));
    }

    @Test
    void resolverEntriesPersistTheirRuntimeValue() {
        Manifest manifest = manifest(Map.of("DYNAMIC", Environment.resolved(() -> "resolved")));

        Map<String, String> persisted = SandboxEnvironment.serializeRuntimeEnvironmentForPersistence(
            manifest, Map.of("DYNAMIC", "runtime-value"));

        assertEquals("runtime-value", persisted.get("DYNAMIC"));
    }

    @Test
    void deserializationDropsKeysTheManifestNoLongerDeclares() {
        Manifest manifest = manifest(Map.of(
            "KEEP", Environment.of("declared"),
            "SECRET", Environment.ephemeral("e")));

        Map<String, String> restored = SandboxEnvironment.deserializePersistedEnvironmentForRuntime(
            manifest, Map.of("KEEP", "persisted", "GONE", "stale", "SECRET", "leaked"),
            Map.of("BASE", "base"));

        assertEquals("persisted", restored.get("KEEP"));
        assertFalse(restored.containsKey("GONE"));
        assertFalse(restored.containsKey("SECRET"));
        assertEquals("base", restored.get("BASE"));
    }

    @Test
    void rehydrationOverlaysFreshlyResolvedReferences() {
        Manifest manifest = manifest(Map.of(
            "STATIC", Environment.of("declared"),
            "DYNAMIC", Environment.resolved(() -> "fresh")));

        Map<String, String> restored = SandboxEnvironment.rehydratePersistedEnvironmentForRuntime(
            manifest, Map.of("STATIC", "persisted", "DYNAMIC", "stale"), Map.of());

        assertEquals("persisted", restored.get("STATIC"));
        assertEquals("fresh", restored.get("DYNAMIC"), "the resolver wins over the persisted value");
    }

    @Test
    void shellNamesAreValidated() {
        SandboxEnvironment.assertShellEnvironmentName("VALID_NAME_1");
        UserError error = assertThrows(UserError.class,
            () -> SandboxEnvironment.assertShellEnvironmentName("BAD-NAME"));
        assertTrue(error.getMessage().contains("BAD-NAME"), error.getMessage());
        assertThrows(UserError.class, () -> SandboxEnvironment.assertShellEnvironmentName("1LEADING"));
        assertThrows(UserError.class, () -> SandboxEnvironment.assertShellEnvironmentName("A B"));
    }
}
