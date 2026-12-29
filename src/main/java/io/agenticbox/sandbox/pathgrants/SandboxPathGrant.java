package io.agenticbox.sandbox.pathgrants;

/**
 * A validated sandbox path grant. Mirrors {@code SandboxPathGrant} in
 * {@code packages/agentic/src/sandbox/pathGrants.ts}.
 *
 * @param path absolute POSIX path visible inside the sandbox
 * @param hostPath absolute native host path, or null when it equals {@code path}
 * @param readOnly whether writes through this grant are rejected
 * @param description optional human-readable description
 */
public record SandboxPathGrant(
        String path,
        String hostPath,
        boolean readOnly,
        String description) {

    public SandboxPathGrant {
        if (hostPath == null) {
            hostPath = "";
        }
        if (description == null) {
            description = "";
        }
    }

    public boolean hasHostPath() {
        return !hostPath.isEmpty();
    }
}
