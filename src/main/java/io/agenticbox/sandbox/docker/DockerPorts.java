package io.agenticbox.sandbox.docker;

import io.agenticbox.sandbox.error.SandboxExposedPortUnavailableError;

/**
 * Resolves the host port docker assigned to an exposed container port. The TypeScript runtime asks
 * docker for the mapping after the container starts (the run arguments use
 * {@code 127.0.0.1::<port>}, so the host side is chosen by the daemon).
 */
public final class DockerPorts {

    private DockerPorts() {}

    /**
     * Parses the output of {@code docker port <container> <port>/tcp}. Accepts IPv4 and IPv6
     * bindings (the host port is always the last {@code :}-separated segment) and tolerates
     * trailing whitespace/newlines.
     */
    public static int parseHostPort(String output) {
        if (output == null || output.isBlank()) {
            throw new SandboxExposedPortUnavailableError("docker did not report a host port binding", null);
        }
        String line = output.strip().lines().findFirst().orElse("").strip();
        int separator = line.lastIndexOf(':');
        if (separator < 0 || separator == line.length() - 1) {
            throw new SandboxExposedPortUnavailableError(
                "unexpected docker port output \"" + line + "\"", null
            );
        }
        String candidate = line.substring(separator + 1).strip();
        try {
            int port = Integer.parseInt(candidate);
            if (port <= 0 || port > 65535) {
                throw new NumberFormatException("out of range");
            }
            return port;
        } catch (NumberFormatException e) {
            throw new SandboxExposedPortUnavailableError(
                "unexpected docker port output \"" + line + "\"", null
            );
        }
    }

    /** The {@code 127.0.0.1::<port>} publish spec used at container creation. */
    public static String publishSpec(int containerPort) {
        if (containerPort <= 0 || containerPort > 65535) {
            throw new SandboxExposedPortUnavailableError(
                "container port must be between 1 and 65535: " + containerPort, null
            );
        }
        return "127.0.0.1::" + containerPort;
    }
}
