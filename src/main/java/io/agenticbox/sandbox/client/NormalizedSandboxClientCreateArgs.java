package io.agenticbox.sandbox.client;

import io.agenticbox.sandbox.archive.SandboxArchiveLimits;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.snapshot.SnapshotSpec;

/**
 * Post-normalization create arguments. Mirrors
 * {@code NormalizedSandboxClientCreateArgs} in {@code client.ts}: the manifest is
 * always present and the optional inputs have been flattened onto the record
 * instead of being read back out of {@link SandboxClientOptions}.
 *
 * @param manifest the manifest to materialize; never {@code null}
 * @param snapshot snapshot to restore first, or {@code null}
 * @param options backend-defined options, never {@code null}
 * @param concurrencyLimits optional ceilings, or {@code null}
 * @param archiveLimits optional archive limits, or {@code null}
 * @param clientEnvironmentPreparation whether the caller declared that it
 *     prepares environment values in its own execution context
 */
public record NormalizedSandboxClientCreateArgs(Manifest manifest, SnapshotSpec snapshot,
                                                SandboxClientOptions options,
                                                SandboxConcurrencyLimits concurrencyLimits,
                                                SandboxArchiveLimits archiveLimits,
                                                boolean clientEnvironmentPreparation) {

    public NormalizedSandboxClientCreateArgs {
        if (manifest == null) {
            throw new IllegalArgumentException("Normalized create args require a manifest.");
        }
        options = options == null ? SandboxClientOptions.empty() : options;
    }
}
