package io.agenticbox.sandbox.client;

import io.agenticbox.sandbox.manifest.Manifest;
import io.agenticbox.sandbox.session.SandboxSession;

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

    default boolean supportsPty() {
        return false;
    }

    SandboxSession create(SandboxClientCreateArgs args);

    /** Convenience overload matching the TypeScript {@code create(manifest, options?)} form. */
    default SandboxSession create(Manifest manifest, SandboxClientOptions options) {
        return create(SandboxClientCreateArgs.of(manifest, options));
    }
}
