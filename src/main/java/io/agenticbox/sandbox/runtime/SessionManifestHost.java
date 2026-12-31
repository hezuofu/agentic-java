package io.agenticbox.sandbox.runtime;

import io.agenticbox.error.UserError;
import io.agenticbox.sandbox.entries.Entry;
import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.manifest.ManifestRecords;
import io.agenticbox.sandbox.session.SandboxEntryMaterializer;
import io.agenticbox.sandbox.session.SandboxManifestApplier;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateProvider;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/**
 * Adapts a live {@link SandboxSession} to {@link ProvidedSessionManifest.Host}, so an additive manifest
 * update can be applied to a session that is already running. Mirrors the {@code session} object the
 * reference passes straight to {@code applyManifestToProvidedSession}.
 *
 * <p><b>Deliberate difference:</b> the reference commits by mutating {@code session.state.manifest}.
 * A JVM session exposes an immutable envelope, so the committed manifest is kept here and reported both
 * through {@link #currentManifest()} (later calls in the same flow see it) and
 * {@link #committedManifest()} (the caller decides whether to store it). The provider is told about the
 * delta separately through {@link SandboxManifestApplier} or {@link SandboxEntryMaterializer}.</p>
 */
public final class SessionManifestHost implements ProvidedSessionManifest.Host {

    private final SandboxSession session;
    private final Object stateIdentity;
    private Manifest committed;

    private SessionManifestHost(SandboxSession session) {
        this.session = Objects.requireNonNull(session, "session");
        this.stateIdentity = session instanceof SandboxSessionStateProvider provider
            ? provider.stateEnvelope()
            : session;
    }

    /** Adapts {@code session}; the session itself is the mutation-queue identity. */
    public static SessionManifestHost of(SandboxSession session) {
        return new SessionManifestHost(session);
    }

    /** Applies {@code target} to {@code session} and returns the manifest the session now exposes. */
    public static CompletableFuture<Manifest> apply(
            SandboxSession session, Manifest target, String runAs) {
        SessionManifestHost host = of(session);
        return ProvidedSessionManifest.applyManifestToProvidedSession(host.stateIdentity, host, target, runAs);
    }

    /** The manifest the last committed update produced, or null before any update. */
    public Manifest committedManifest() {
        return committed;
    }

    @Override
    public Manifest currentManifest() {
        if (committed != null) {
            return committed;
        }
        if (session instanceof SandboxSessionStateProvider provider) {
            return ManifestRecords.deserialize(provider.stateEnvelope().manifest());
        }
        throw new UserError(
            "Provided sandbox sessions must expose their state to receive a manifest update.", null);
    }

    @Override
    public void commitManifest(Manifest manifest) {
        this.committed = manifest;
    }

    @Override
    public boolean supportsApplyManifest() {
        return session instanceof SandboxManifestApplier;
    }

    @Override
    public void applyManifest(Manifest delta, String runAs) {
        ((SandboxManifestApplier) session).applyManifest(delta, runAs);
    }

    @Override
    public boolean supportsMaterializeEntry() {
        return session instanceof SandboxEntryMaterializer;
    }

    @Override
    public void materializeEntry(String path, Entry entry, String runAs) {
        ((SandboxEntryMaterializer) session).materializeEntry(path, entry);
    }
}
