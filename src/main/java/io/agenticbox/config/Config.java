package io.agenticbox.config;

import java.util.Locale;
import java.util.Map;

/**
 * Environment-driven configuration, mirroring {@code src/config.ts}.
 *
 * <p>The TypeScript module reads flags through shims so the same code runs in Node and in the
 * browser. On the JVM the process environment is always the source, so {@link #loadEnv()} maps
 * straight onto {@link System#getenv()} and both {@code isBrowserEnvironment()} helpers reduce to
 * {@code false}. Flags follow the TypeScript truth table exactly: only {@code "true"}/{@code "1"}
 * enable and {@code "false"}/{@code "0"} disable; any other value falls back to the caller's
 * default.</p>
 */
public final class Config {
    private Config() {}

    /** The namespace of the process environment; present for parity with the shim API. */
    public static Map<String, String> loadEnv() {
        return System.getenv();
    }

    /** On the JVM there is no browser runtime, so this is always {@code false}. */
    public static boolean isBrowserEnvironment() {
        return false;
    }

    /** Reads an environment flag with a default of {@code false}. */
    public static boolean isEnabled(String flagName) {
        return isEnabled(flagName, false);
    }

    /** Reads an environment flag, falling back to {@code defaultValue} when unset or unparsable. */
    public static boolean isEnabled(String flagName, boolean defaultValue) {
        String flagValue = loadEnv().get(flagName);
        if (flagValue == null) {
            return defaultValue;
        }
        switch (flagValue) {
            case "true":
            case "1":
                return true;
            case "false":
            case "0":
                return false;
            default:
                return defaultValue;
        }
    }

    /**
     * {@code null} until a caller overrides it, so {@link #shouldSuppressSensitiveData(String)}
     * can tell "no override" from "override to false".
     */
    private static Boolean sensitiveDataLoggingEnabledOverride;

    /**
     * Enables or disables sensitive model and tool data logging programmatically; the override
     * takes precedence over the environment flags. Mirrors the TypeScript {@code TypeError} for a
     * non-boolean value by clearing the override and throwing.
     */
    public static void setSensitiveDataLoggingEnabled(Boolean enabled) {
        if (enabled == null) {
            sensitiveDataLoggingEnabledOverride = Boolean.FALSE;
            throw new IllegalArgumentException(
                    "Sensitive data logging can only be enabled or disabled with a boolean value.");
        }
        sensitiveDataLoggingEnabledOverride = enabled;
    }

    /** Clears the programmatic override so the environment flags apply again. */
    public static void resetSensitiveDataLoggingEnabled() {
        sensitiveDataLoggingEnabledOverride = null;
    }

    static boolean shouldSuppressSensitiveData(String flagName) {
        if (sensitiveDataLoggingEnabledOverride != null) {
            return !sensitiveDataLoggingEnabledOverride;
        }
        return isEnabled(flagName, true);
    }

    /** Whether {@code OPENAI_AGENTS_DISABLE_TRACING} turns tracing off, ignoring test defaults. */
    public static boolean isTracingDisabledByEnvironment() {
        return isEnabled("OPENAI_AGENTS_DISABLE_TRACING");
    }

    /**
     * Whether tracing is globally disabled: always in a browser, by default under
     * {@code NODE_ENV=test}, otherwise by the environment flag.
     */
    public static boolean tracingDisabled() {
        if (isBrowserEnvironment()) {
            return true;
        }
        String nodeEnv = loadEnv().get("NODE_ENV");
        if (nodeEnv != null && nodeEnv.toLowerCase(Locale.ROOT).equals("test")) {
            return true;
        }
        return isTracingDisabledByEnvironment();
    }

    /** Whether sensitive model data must be kept out of logs. */
    public static boolean dontLogModelData() {
        return shouldSuppressSensitiveData("OPENAI_AGENTS_DONT_LOG_MODEL_DATA");
    }

    /** Whether sensitive tool data must be kept out of logs. */
    public static boolean dontLogToolData() {
        return shouldSuppressSensitiveData("OPENAI_AGENTS_DONT_LOG_TOOL_DATA");
    }
}
