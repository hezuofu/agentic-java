package io.agenticbox.sandbox.client;

import io.agenticbox.sandbox.manifest.Manifest;

/**
 * Options for reusing a preserved same-process session, mirroring
 * {@code SandboxPreservedSessionReuseOptions} in {@code client.ts}.
 *
 * @param clientOptions backend options for the reused session
 * @param revalidateManifestEntries re-validate the entries materialized when the backend was
 *     created before accepting the reuse
 * @param trustedManifest current trusted manifest, authoritative for environment preparation;
 *     once reuse is accepted the runtime binds its environment and SDK policies to the
 *     provider-returned manifest while keeping provider-owned structural fields
 */
public record SandboxPreservedSessionReuseOptions(SandboxClientOptions clientOptions,
                                                  Boolean revalidateManifestEntries,
                                                  Manifest trustedManifest) {

    public static final SandboxPreservedSessionReuseOptions NONE =
            new SandboxPreservedSessionReuseOptions(null, null, null);

    public static SandboxPreservedSessionReuseOptions of(Manifest trustedManifest) {
        return new SandboxPreservedSessionReuseOptions(null, null, trustedManifest);
    }

    public boolean revalidatesManifestEntries() {
        return Boolean.TRUE.equals(revalidateManifestEntries);
    }

    public SandboxPreservedSessionReuseOptions withRevalidation(boolean revalidate) {
        return new SandboxPreservedSessionReuseOptions(clientOptions, revalidate, trustedManifest);
    }

    public static SandboxPreservedSessionReuseOptions orNone(
            SandboxPreservedSessionReuseOptions options) {
        return options == null ? NONE : options;
    }
}
