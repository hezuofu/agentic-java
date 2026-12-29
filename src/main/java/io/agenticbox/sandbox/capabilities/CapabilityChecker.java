package io.agenticbox.sandbox.capabilities;

import io.agenticbox.sandbox.error.SandboxUnsupportedFeatureError;
import java.util.Map;

/**
 * Explicit capability gating. Rather than failing silently or pretending a
 * backend exists, callers must request a capability and receive a clear
 * {@link SandboxUnsupportedFeatureError} when it is not available.
 */
public final class CapabilityChecker {
    private CapabilityChecker() {}

    public static void require(SandboxCapabilities capabilities, CapabilityType type) {
        if (!capabilities.supports(type)) {
            throw new SandboxUnsupportedFeatureError(
                    unsupportedMessage(type),
                    Map.of("capability", type.name().toLowerCase(java.util.Locale.ROOT)));
        }
    }

    /** PTY is never available on a plain JVM; always throws when requested. */
    public static void requirePty() {
        throw new SandboxUnsupportedFeatureError(
                "PTY support is not available in the JVM sandbox. Use non-interactive pipes (tty=false).",
                Map.of("capability", "pty"));
    }

    public static void requireDocker(SandboxCapabilities capabilities) {
        if (!capabilities.docker()) {
            throw new SandboxUnsupportedFeatureError(
                    "Docker is not available on this host. The Docker sandbox backend is unavailable.",
                    Map.of("capability", "docker"));
        }
    }

    private static String unsupportedMessage(CapabilityType type) {
        return switch (type) {
            case PTY -> "PTY support is not available in the JVM sandbox.";
            case DOCKER -> "Docker is not available on this host.";
            case RUN_AS_USER -> "Running processes as a different user is not supported on this host.";
            case POSIX_PERMISSIONS -> "POSIX file permissions are not supported on this host.";
            case SIGNALS -> "Process signal delivery is not supported on this host.";
            default -> "Capability is not supported by this sandbox backend.";
        };
    }
}
