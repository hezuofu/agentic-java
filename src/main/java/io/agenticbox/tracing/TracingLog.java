package io.agenticbox.tracing;

import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Minimal logger for the tracing package. Uses {@code java.util.logging} so the
 * package has no logging dependency; messages mirror the TypeScript SDK's
 * {@code logger.warn}/{@code logger.debug}/{@code logger.error} calls.
 */
public final class TracingLog {
    private static final Logger LOG = Logger.getLogger("io.agenticbox.tracing");

    private TracingLog() {}

    public static void debug(String message) {
        LOG.fine(message);
    }

    public static void warn(String message) {
        LOG.warning(message);
    }

    public static void error(String message) {
        LOG.severe(message);
    }

    public static void error(String message, Throwable error) {
        LOG.log(Level.SEVERE, message, error);
    }
}
