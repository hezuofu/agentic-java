package io.agenticbox.sandbox.client;

import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;

/**
 * Resume support for sandbox clients. Split out of {@link SandboxClient} so a backend that cannot
 * reattach to an existing session says so explicitly instead of failing at runtime with a vague
 * error.
 */
public interface SandboxResumeClient {

    /** Reattaches to the session described by {@code state}. */
    SandboxSession resume(ResumeArgs args);

    record ResumeArgs(SandboxSessionStateEnvelope state, Manifest manifest) {}
}
