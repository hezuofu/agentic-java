package io.agenticbox.sandbox.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.sandbox.archive.SandboxArchiveLimits;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.snapshot.SnapshotSpec;
import java.util.LinkedHashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Normalization of sandbox client create arguments, mirroring client.ts. */
class SandboxClientCreateArgsTest {

    @Test
    void manifestOnlyCallReadsSnapshotAndLimitsOutOfClientOptions() {
        SnapshotSpec snapshot = spec("snap-1");
        SandboxConcurrencyLimits limits = SandboxConcurrencyLimits.manifestEntries(10);
        SandboxArchiveLimits archiveLimits = SandboxArchiveLimits.builder().maxMembers(5L).build();
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("snapshot", snapshot);
        raw.put("concurrencyLimits", limits);
        raw.put("archiveLimits", archiveLimits);

        NormalizedSandboxClientCreateArgs normalized =
            SandboxClientCreateArgs.of(manifest(), SandboxClientOptions.of(raw)).normalize();

        assertSame(snapshot, normalized.snapshot());
        assertSame(limits, normalized.concurrencyLimits());
        assertSame(archiveLimits, normalized.archiveLimits());
        assertEquals(3, normalized.options().asMap().size(),
            "options are forwarded as-is; the readers only copy values out");
    }

    @Test
    void explicitArgsWinOverOptionsForTheSameSlot() {
        SnapshotSpec explicit = spec("explicit");
        SandboxClientCreateArgs args = new SandboxClientCreateArgs(explicit, manifest(),
            SandboxClientOptions.of(Map.of("snapshot", spec("from-options"))), null, null);

        assertSame(explicit, args.normalize().snapshot());
    }

    @Test
    void missingManifestNormalizesToAnEmptyManifest() {
        NormalizedSandboxClientCreateArgs normalized = SandboxClientCreateArgs.of((Manifest) null, null).normalize();

        assertEquals("/workspace", normalized.manifest().root());
        assertTrue(normalized.manifest().entries().isEmpty());
        assertTrue(normalized.manifest().environment().isEmpty());
    }

    @Test
    void optionReadersIgnoreValuesOfTheWrongShape() {
        Map<String, Object> raw = new LinkedHashMap<>();
        raw.put("snapshot", "not-a-snapshot");
        raw.put("concurrencyLimits", "not-limits");
        raw.put("archiveLimits", "not-limits");
        SandboxClientOptions options = SandboxClientOptions.of(raw);

        assertNull(options.snapshotOption());
        assertNull(options.concurrencyLimitsOption());
        assertNull(options.archiveLimitsOption());
        assertEquals("not-a-snapshot", options.get("snapshot"));
        assertTrue(options.contains("snapshot"));
    }

    @Test
    void nullOptionsCollapseToTheEmptySingleton() {
        SandboxClientCreateArgs args = new SandboxClientCreateArgs(null, manifest(), null, null, null);
        assertSame(SandboxClientOptions.empty(), args.options());
        assertTrue(args.normalize().options().isEmpty());
    }

    @Test
    void clientEnvironmentPreparationIsCarriedThrough() {
        assertTrue(SandboxClientCreateArgs.of(manifest(), null).normalize(true)
            .clientEnvironmentPreparation());
        assertTrue(!SandboxClientCreateArgs.of(manifest(), null).normalize()
            .clientEnvironmentPreparation());
    }

    @Test
    void normalizedArgsRequireAManifest() {
        assertThrows(IllegalArgumentException.class,
            () -> new NormalizedSandboxClientCreateArgs(null, null, null, null, null, false));
    }

    @Test
    void concurrencyLimitsOverlayAndUnboundedness() {
        SandboxConcurrencyLimits partial = new SandboxConcurrencyLimits(4, null);
        SandboxConcurrencyLimits overlay = partial.overlay(new SandboxConcurrencyLimits(null, 8));

        assertEquals(4, overlay.manifestEntries());
        assertEquals(8, overlay.localDirFiles());
        assertTrue(!overlay.isUnbounded());
        assertTrue(SandboxConcurrencyLimits.NONE.isUnbounded());
        assertSame(partial, partial.overlay(null));
    }

    private static Manifest manifest() {
        return Manifest.builder().root("/workspace").build();
    }

    /** Minimal spec; identity matters because the readers copy references through. */
    private static SnapshotSpec spec(String type) {
        return new SnapshotSpec() {
            @Override
            public String type() {
                return type;
            }
        };
    }
}
