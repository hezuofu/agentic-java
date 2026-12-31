package io.agenticbox.state;

import io.agenticbox.error.UserError;
import java.util.List;

/** Schema versions understood by the run-state envelope. */
public final class RunStateSchema {
    public static final String CURRENT_SCHEMA_VERSION = "1.28";
    public static final String JAVA_STATE_DIALECT = "agentic-java-v1";
    public static final List<String> SUPPORTED_SCHEMA_VERSIONS = List.of(
            "1.0", "1.1", "1.2", "1.3", "1.4", "1.5", "1.6", "1.7", "1.8", "1.9",
            "1.10", "1.11", "1.12", "1.13", "1.14", "1.15", "1.16", "1.17", "1.18",
            "1.19", "1.20", "1.21", "1.22", "1.23", "1.24", "1.25", "1.26", "1.27",
            "1.28");

    private RunStateSchema() {}

    public static void requireSupported(String schemaVersion) {
        if (schemaVersion == null || schemaVersion.isBlank()) {
            throw new UserError("Run state is missing schema version");
        }
        if (!SUPPORTED_SCHEMA_VERSIONS.contains(schemaVersion)) {
            throw new UserError("Unsupported run state schema version: " + schemaVersion);
        }
    }

    /**
     * Whether {@code schemaVersion} is at or past {@code minimum}, used to decide whether a checkpoint
     * carries a feature directly or has to have it inferred the way older state was.
     */
    public static boolean atLeast(String schemaVersion, String minimum) {
        if (schemaVersion == null || minimum == null) return false;
        return Integer.compare(index(schemaVersion), index(minimum)) >= 0;
    }

    private static int index(String schemaVersion) {
        return SUPPORTED_SCHEMA_VERSIONS.indexOf(schemaVersion);
    }
}
