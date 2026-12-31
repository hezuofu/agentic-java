package io.agenticbox.sandbox.client;

import io.agenticbox.sandbox.archive.SandboxArchiveLimits;
import io.agenticbox.sandbox.manifest.Manifest;

/**
 * Options for reattaching to an existing session, mirroring
 * {@code SandboxClientResumeOptions} in {@code client.ts}.
 *
 * @param archiveLimits ceilings applied while reading the provider state, or {@code null} for the
 *     backend default
 * @param clientOptions backend options for the reattached session
 * @param trustedManifest current trusted manifest. A resuming backend must treat it as
 *     authoritative for environment preparation: persisted provider state is untrusted input and
 *     must not override it, and resolved values must never come back through runner-visible or
 *     serialized session state
 */
public record SandboxClientResumeOptions(SandboxArchiveLimits archiveLimits,
                                         SandboxClientOptions clientOptions,
                                         Manifest trustedManifest) {

    public static final SandboxClientResumeOptions NONE =
            new SandboxClientResumeOptions(null, null, null);

    public static SandboxClientResumeOptions of(Manifest trustedManifest) {
        return new SandboxClientResumeOptions(null, null, trustedManifest);
    }

    public SandboxClientResumeOptions withArchiveLimits(SandboxArchiveLimits limits) {
        return new SandboxClientResumeOptions(limits, clientOptions, trustedManifest);
    }

    public SandboxClientResumeOptions withClientOptions(SandboxClientOptions options) {
        return new SandboxClientResumeOptions(archiveLimits, options, trustedManifest);
    }

    /** Absent options read as {@link #NONE}, so callers need no null branch. */
    public static SandboxClientResumeOptions orNone(SandboxClientResumeOptions options) {
        return options == null ? NONE : options;
    }
}
