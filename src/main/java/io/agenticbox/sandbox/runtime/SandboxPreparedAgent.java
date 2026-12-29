package io.agenticbox.sandbox.runtime;

import io.agenticbox.sandbox.session.SandboxSession;
import java.util.List;

/**
 * Result of preparing a sandbox agent for one turn: the live session, the capabilities bound to it,
 * the rewritten turn input, and the memory capability when there is one.
 *
 * <p>The TS runtime returns a cloned agent instead, because agents are plain objects there. The JVM
 * {@code Agent} is a final class, so preparation hands back the pieces the caller composes with
 * rather than pretending to return an agent clone.
 *
 * @param session live session the capabilities are bound to
 * @param agentKey registry key of the session
 * @param agentName name the session was registered under
 * @param capabilities capabilities in definition order
 * @param input turn input after every capability processed it
 * @param activeMemory memory binding, or null when the agent has no memory capability
 */
public record SandboxPreparedAgent(
    SandboxSession session,
    String agentKey,
    String agentName,
    List<SandboxCapability> capabilities,
    List<?> input,
    SandboxMemoryBinding activeMemory
) {

    public SandboxPreparedAgent {
        capabilities = capabilities == null ? List.of() : List.copyOf(capabilities);
        input = input == null ? List.of() : List.copyOf(input);
    }

    /** Memory capability bound to the session, with the user the commands run as. */
    public record SandboxMemoryBinding(SandboxSession session, SandboxCapability capability, String runAs) {}
}
