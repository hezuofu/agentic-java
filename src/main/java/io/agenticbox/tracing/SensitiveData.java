package io.agenticbox.tracing;

/**
 * Central sensitive-data redaction switch used by exporters and tracing log
 * messages. Mirrors the {@code logger.dontLogModelData}/{@code dontLogToolData}
 * flags and {@code setSensitiveDataLoggingEnabled} from the TypeScript SDK.
 *
 * <p>Defaults preserve sensitive data (redaction off) unless the caller opts in.</p>
 */
public final class SensitiveData {
    private static volatile boolean dontLogModelData;
    private static volatile boolean dontLogToolData;

    private SensitiveData() {}

    public static boolean dontLogModelData() {
        return dontLogModelData;
    }

    public static boolean dontLogToolData() {
        return dontLogToolData;
    }

    /** True when any sensitive-data category should be redacted. */
    public static boolean redacted() {
        return dontLogModelData || dontLogToolData;
    }

    /** Mirrors {@code setSensitiveDataLoggingEnabled}: one switch for both categories. */
    public static void setSensitiveDataLoggingEnabled(boolean enabled) {
        dontLogModelData = !enabled;
        dontLogToolData = !enabled;
    }

    public static void setDontLogModelData(boolean value) {
        dontLogModelData = value;
    }

    public static void setDontLogToolData(boolean value) {
        dontLogToolData = value;
    }
}
