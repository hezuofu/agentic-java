package io.agenticbox.sandbox.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.archive.SandboxArchiveLimits;
import io.agenticbox.sandbox.manifest.Manifest;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Resume, reuse, serialization and run-config option shapes from client.ts. */
class SandboxClientOptionsShapesTest {

    @Test
    void resumeOptionsDefaultToNone() {
        assertEquals(SandboxClientResumeOptions.NONE,
                SandboxClientResumeOptions.orNone(null));
        assertNull(SandboxClientResumeOptions.NONE.trustedManifest());
    }

    @Test
    void resumeOptionsCarryTheTrustedManifest() {
        Manifest manifest = Manifest.builder().build();
        var options = SandboxClientResumeOptions.of(manifest)
                .withArchiveLimits(new SandboxArchiveLimits(1L, 2L, 3L))
                .withClientOptions(SandboxClientOptions.empty());

        assertEquals(manifest, options.trustedManifest());
        assertEquals(1L, options.archiveLimits().maxInputBytes());
        assertEquals(SandboxClientOptions.empty(), options.clientOptions());
    }

    @Test
    void serializationFlagsDistinguishAbsentFromFalse() {
        assertNull(SandboxSessionSerializationOptions.NONE.preserveOwnedSession());
        assertFalse(SandboxSessionSerializationOptions.NONE.preservesOwnedSession());

        var preserving = SandboxSessionSerializationOptions.preserving();
        assertTrue(preserving.preservesOwnedSession());
        assertFalse(preserving.reusesLiveSession());
        assertFalse(preserving.closesAfterSerialize());
    }

    @Test
    void reuseOptionsExposeRevalidation() {
        assertFalse(SandboxPreservedSessionReuseOptions.NONE.revalidatesManifestEntries());
        assertEquals(SandboxPreservedSessionReuseOptions.NONE,
                SandboxPreservedSessionReuseOptions.orNone(null));

        var options = SandboxPreservedSessionReuseOptions.NONE.withRevalidation(true);
        assertTrue(options.revalidatesManifestEntries());
    }

    @Test
    void validationInputDistinguishesProvenance() {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("id", "abc");

        var explicit = new SandboxSessionResumeValidationInput.Explicit(raw);
        raw.put("id", "changed");

        assertEquals("abc", explicit.state().get("id"), "state is copied on construction");
        assertTrue(new SandboxSessionResumeValidationInput.FromRunState(Map.of())
                instanceof SandboxSessionResumeValidationInput);
        assertThrows(IllegalArgumentException.class,
                () -> new SandboxSessionResumeValidationInput.Explicit(null));
    }

    @Test
    void runConfigReportsASingleSource() {
        assertNull(new SandboxRunConfig(null, null, null, null, null, null, null, null, null)
                .sessionSource());
        assertEquals("manifest", SandboxRunConfig.forManifest(Manifest.builder().build())
                .sessionSource());
        assertEquals("snapshot", new SandboxRunConfig(null, null, null, null, null,
                () -> "snap-1", null, null, null).sessionSource());
    }

    @Test
    void runConfigRejectsAbsoluteCwd() {
        assertThrows(IllegalArgumentException.class,
                () -> SandboxRunConfig.forManifest(Manifest.builder().build()).withCwd("/tmp"));
        assertThrows(IllegalArgumentException.class,
                () -> SandboxRunConfig.forManifest(Manifest.builder().build()).withCwd(" "));
        assertEquals("work", SandboxRunConfig.forManifest(Manifest.builder().build())
                .withCwd("work").cwd());
    }
}
