package io.agenticbox.sandbox.client;

import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.SandboxSession;
import io.agenticbox.sandbox.session.SandboxSessionStateEnvelope;

/**
 * Creates sandbox sessions from a manifest. Mirrors {@code SandboxClient} in
 * client.ts. The main session will integrate this SPI with the Platform layer.
 *
 * <p>Creation takes {@link SandboxClientCreateArgs}, which carries the same
 * inputs as the TypeScript {@code SandboxClientCreateArgs}: snapshot, manifest,
 * backend options, concurrency ceilings and archive limits. Call
 * {@link SandboxClientCreateArgs#normalize()}) before touching provider state so
 * mount credential boundaries are validated first.</p>
 */
public interface SandboxClient {
    String backendId();

    /**
     * How the sandbox environment comes into existence, mirroring {@code environmentPreparation} in
     * {@code client.ts}: {@code "client"} means the caller resolves the manifest environment and the
     * backend only materializes it, so persisted state must say so. {@code null} means the runtime
     * prepares the environment.
     */
    default String environmentPreparation() {
        return null;
    }

    /** True when this backend declares {@code environmentPreparation: 'client'}. */
    default boolean preparesEnvironment() {
        return "client".equals(environmentPreparation());
    }

    /**
     * True when this backend can describe a live session through {@link #stateEnvelope}. Mirrors the
     * {@code client.serializeSessionState} capability check in the reference runtime: only such a
     * backend can preserve an owned session across turns, so only it gets the hook-only pre-stop phase
     * before release.
     */
    default boolean canSerializeSessionState() {
        return false;
    }

    /**
     * True when this backend declares {@code serializedSessionStateRequiresFreshCreation}: its
     * persisted provider state cannot authenticate enough backend authority to reconnect safely, so
     * only a same-process live session may be reused. Resume must then refuse rather than retry.
     */
    default boolean serializedSessionStateRequiresFreshCreation() {
        return false;
    }

        /**
     * Whether this backend can describe an owned session well enough to persist it. Mirrors
     * {@code canPersistOwnedSessionState}: a backend that cannot reattach to a session it owns must
     * say so, and the runtime then leaves that agent key out of the persisted state instead of writing
     * an entry it could never use. Only consulted for owned sessions that are not being preserved.
     */
    default boolean canPersistOwnedSessionState(SandboxSessionStateEnvelope state) {
        return true;
    }

    /**
     * Whether a live handle may be reused on the next turn, mirroring
     * {@code canReusePreservedOwnedSession}. The runtime additionally revalidates mount authority; this
     * hook covers provider-specific reasons (an expired credential lease, a reclaim window) that only
     * the backend can see. Returns true by default, so a backend without an opinion loses nothing.
     */
    default boolean canReusePreservedOwnedSession(
        SandboxSessionStateEnvelope state, Manifest trustedManifest
    ) {
        return true;
    }

/**
     * True when a rejected same-process live handle cannot be resumed from its serialized state and
     * must be replaced through the normal create path. Mirrors
     * {@code preservedOwnedSessionReuseRejectionRequiresFreshCreation}.
     */
    default boolean preservedOwnedSessionReuseRejectionRequiresFreshCreation() {
        return false;
    }

    /**
     * True when the current trusted options make {@code state} unsafe to resume, mirroring
     * {@code serializedSessionStateRequiresFreshCreationForOptions}. The runtime then replaces a
     * same-process live session it can authorize cleanup for, and fails closed for untrusted state.
     */
    default boolean requiresFreshCreationForOptions(SandboxSessionStateEnvelope state) {
        return false;
    }

    /**
     * Maps a trusted manifest onto the provider-owned root the persisted state was written against,
     * mirroring {@code resolveTrustedManifestForResume}. Runs before security-sensitive resume checks.
     */
    default Manifest resolveTrustedManifestForResume(Manifest manifest) {
        return manifest;
    }

    /**
     * Rebinds provider environment defaults for a resume, mirroring
     * {@code resolveTrustedEnvironmentForResume}. The values handed in are already resolved from the
     * current trusted manifest and must take precedence over provider defaults, so callers merge this
     * result *under* them.
     */
    default java.util.Map<String, String> resolveTrustedEnvironmentForResume(
        java.util.Map<String, String> environment
    ) {
        return environment;
    }

    /**
     * Synchronously validates resume policy before the environment is materialized, mirroring
     * {@code validateSessionStateForResume}. Implementations throw; a no-op default keeps backends that
     * have no opinion from having to declare one.
     */
    default void validateSessionStateForResume(SandboxSessionStateEnvelope state) {}

    default boolean supportsPty() {
        return false;
    }

    /**
     * True when this backend accepts the runtime's default snapshot spec, mirroring
     * {@code client.supportsDefaultOptions} in {@code client.ts}. Such a backend gets a local
     * snapshot when the run config names none; one that cannot handle a default is left to its own
     * defaults instead of being forced into a local snapshot it never asked for.
     */
    default boolean supportsDefaultOptions() {
        return false;
    }

    SandboxSession create(SandboxClientCreateArgs args);

    /** Convenience overload matching the TypeScript {@code create(manifest, options?)} form. */
    default SandboxSession create(Manifest manifest, SandboxClientOptions options) {
        return create(SandboxClientCreateArgs.of(manifest, options));
    }

    /**
     * Serializes a live session into the persisted state envelope, mirroring the reference
     * {@code client.serializeSessionState}. Backends that cannot describe their sessions return
     * {@code null}; the runtime manager then reports the state as unavailable instead of inventing
     * one.
     *
     * @param session live session to snapshot
     * @param manifest trusted manifest the session was created from
     */
    default SandboxSessionStateEnvelope stateEnvelope(SandboxSession session, Manifest manifest) {
        return null;
    }
}
