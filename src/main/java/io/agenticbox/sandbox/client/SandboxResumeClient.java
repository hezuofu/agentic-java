package io.agenticbox.sandbox.client;

import io.agenticbox.sandbox.archive.SandboxArchiveLimits;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;

/**
 * Resume support for sandbox clients. Split out of {@link SandboxClient} so a backend that cannot
 * reattach to an existing session says so explicitly instead of failing at runtime with a vague
 * error.
 */
public interface SandboxResumeClient {

    /** Reattaches to the session described by {@code args}. */
    SandboxSession resume(ResumeArgs args);

    /**
     * Resume arguments. Mirrors {@code SandboxClientResumeOptions}: the trusted manifest plus the
     * two call-level overrides a caller may pass — archive limits and backend client options.
     *
     * @param state persisted session state
     * @param manifest trusted manifest, or null to read the persisted one
     * @param archiveLimits call-level archive limit override, or null to use the client's own
     * @param clientOptions call-level backend option override, or null
     */
    record ResumeArgs(SandboxSessionStateEnvelope state, Manifest manifest,
                      SandboxArchiveLimits archiveLimits, Object clientOptions) {

        /** Args with only the state and trusted manifest, keeping the client's own overrides. */
        public ResumeArgs(SandboxSessionStateEnvelope state, Manifest manifest) {
            this(state, manifest, null, null);
        }
    }
}
