package io.agenticbox.sandbox.client;

import io.agenticbox.sandbox.archive.SandboxArchiveLimits;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.mount.MountSecurity;
import io.agenticbox.sandbox.snapshot.SnapshotSpec;
import java.util.Map;

/**
 * Arguments accepted by {@link SandboxClient#create}. Mirrors
 * {@code SandboxClientCreateArgs} in {@code client.ts}, including both call
 * shapes the TypeScript {@code SandboxClientCreate} overloads expose:
 * {@code create(args)} and {@code create(manifest, options)}.
 *
 * @param snapshot optional snapshot to restore before materializing entries
 * @param manifest manifest input; {@code null} normalizes to an empty manifest
 * @param options backend-defined options
 * @param concurrencyLimits optional per-create ceilings
 * @param archiveLimits optional archive limits, {@code null} meaning "unlimited/deferred"
 */
public record SandboxClientCreateArgs(SnapshotSpec snapshot, Manifest manifest,
                                      SandboxClientOptions options,
                                      SandboxConcurrencyLimits concurrencyLimits,
                                      SandboxArchiveLimits archiveLimits) {

    public SandboxClientCreateArgs {
        options = options == null ? SandboxClientOptions.empty() : options;
    }

    /** Shape used by the {@code create(manifest, options?)} overload. */
    public static SandboxClientCreateArgs of(Manifest manifest, SandboxClientOptions options) {
        return new SandboxClientCreateArgs(null, manifest, options, null, null);
    }

    public static SandboxClientCreateArgs of(Manifest manifest) {
        return of(manifest, SandboxClientOptions.empty());
    }

    public static SandboxClientCreateArgs of(SnapshotSpec snapshot, Manifest manifest) {
        return new SandboxClientCreateArgs(snapshot, manifest, SandboxClientOptions.empty(), null, null);
    }

    /**
     * Normalizes these arguments the way {@code normalizeSandboxClientCreateArgs}
     * does: mount credential boundaries are validated before any provider side
     * effect, and a missing manifest becomes an empty one.
     *
     * <p>{@code Manifest} is immutable in Java, so the {@code cloneManifest} step
     * of the TypeScript implementation has no observable counterpart here; the
     * returned manifest is the same instance.</p>
     *
     * <p>Snapshot, concurrency limits and archive limits fall back to the same
     * keys in {@link SandboxClientOptions}. That is exactly what the TypeScript
     * implementation does for its {@code create(manifest, options)} overload, and
     * Java cannot tell that overload apart from an args-shaped call that left
     * those fields unset, so the fallback applies to both. An explicit field
     * always wins; a {@code null} archive limit therefore reads as "defer to the
     * options value, else unlimited".</p>
     *
     * <p>{@code clientEnvironmentPreparation} mirrors the
     * {@code environmentPreparation: 'client'} option. In TypeScript it makes the
     * environment-credential validation keep names whose manifest values are
     * still unresolved references; here it does the same through
     * {@link MountSecurity#validateMountEnvironmentCredentialBoundaries(Manifest, Map, boolean)}:
     * a resolver-backed value the caller has not resolved counts as deferred instead of missing, so
     * a client-owned environment is not rejected as a half-configured credential.</p>
     */
    public NormalizedSandboxClientCreateArgs normalize(boolean clientEnvironmentPreparation) {
        Manifest normalizedManifest = manifest == null ? Manifest.builder().build() : manifest;
        MountSecurity.validateMountCredentialBoundaries(normalizedManifest);
        MountSecurity.validateMountEnvironmentCredentialBoundaries(
                normalizedManifest, java.util.Map.of(), clientEnvironmentPreparation);
        return new NormalizedSandboxClientCreateArgs(normalizedManifest,
                snapshot != null ? snapshot : options.snapshotOption(),
                options,
                concurrencyLimits != null ? concurrencyLimits : options.concurrencyLimitsOption(),
                archiveLimits != null ? archiveLimits : options.archiveLimitsOption(),
                clientEnvironmentPreparation);
    }

    public NormalizedSandboxClientCreateArgs normalize() {
        return normalize(false);
    }
}
