package io.agenticbox.sandbox.session;

/**
 * Optional capability of a live sandbox session: expose the state needed to persist and later
 * resume it. The JVM {@link SandboxSession} SPI only guarantees exec/file/snapshot operations, so
 * the runtime asks for this interface instead of assuming every backend can be serialized.
 */
public interface SandboxSessionStateProvider {

    /** Current persisted form of this session. Must not be null. */
    SandboxSessionStateEnvelope stateEnvelope();
}
