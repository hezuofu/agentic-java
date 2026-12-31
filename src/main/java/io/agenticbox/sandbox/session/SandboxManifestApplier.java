package io.agenticbox.sandbox.session;

import io.agenticbox.sandbox.manifest.Manifest;

/**
 * Optional session SPI for applying a manifest delta to a live workspace. Mirrors the
 * {@code applyManifest} hook in {@code SandboxSessionLike}: the runtime uses it when a provided
 * session is already running and only an additive update may be applied.
 *
 * <p>The manifest handed in is a delta, not the whole topology, and it has already passed validation.
 * A backend that cannot apply manifests must not implement this interface; callers fall back to
 * {@link SandboxEntryMaterializer} or fail with a typed error.</p>
 */
public interface SandboxManifestApplier {

    /**
     * Applies {@code delta} to the live session and returns the manifest the session now exposes.
     *
     * @param runAs user the update runs as; null for the backend default
     */
    Manifest applyManifest(Manifest delta, String runAs);
}
