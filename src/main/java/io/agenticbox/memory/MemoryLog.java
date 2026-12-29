package io.agenticbox.memory;

import java.util.logging.Logger;

/** Minimal logger for the memory package (mirrors {@code logger.debug}). */
public final class MemoryLog {
    private static final Logger LOG = Logger.getLogger("io.agenticbox.memory");

    private MemoryLog() {
    }

    public static void debug(String message) {
        LOG.fine(message);
    }
}
