package io.agenticbox.tools.hosted;

/**
 * Raised when a hosted tool feature that this port does not implement is used:
 * PTY allocation, Docker/container execution, or cloud-hosted shell
 * environments. Real hosted providers remain behind the SPI interfaces; this
 * exception makes unsupported behavior fail explicitly rather than silently
 * degrading.
 */
public class UnsupportedHostedFeatureException extends RuntimeException {
    public UnsupportedHostedFeatureException(String message) {
        super(message);
    }

    public UnsupportedHostedFeatureException(String message, Throwable cause) {
        super(message, cause);
    }
}
