package io.agenticbox.tracing;

/**
 * Global tracing configuration, mirroring {@code tracing/config.ts}.
 *
 * <p>The static {@code disabled} flag is the process-wide switch consulted by
 * exporters (equivalent to {@code tracing.disabled} in the TS SDK). The record
 * carries per-call configuration ({@code apiKey},
 * {@code includeTaskAndTurnSpans}).</p>
 */
public record TracingConfig(String apiKey, Boolean includeTaskAndTurnSpans) {

    public static final TracingConfig DEFAULT = new TracingConfig(null, null);

    private static volatile boolean globalDisabled;

    public static boolean disabled() {
        return globalDisabled;
    }

    public static void setDisabled(boolean disabled) {
        globalDisabled = disabled;
    }

    /** Mirrors {@code includeTaskAndTurnSpans(config)}; defaults to {@code true}. */
    public static boolean includeTaskAndTurnSpans(TracingConfig config) {
        return config == null || config.includeTaskAndTurnSpans() == null
                ? true
                : config.includeTaskAndTurnSpans();
    }

    /** Mirrors {@code mergeTracingConfig}; returns {@code null} when every config is null/empty. */
    public static TracingConfig merge(TracingConfig... configs) {
        String apiKey = null;
        Boolean includeTaskAndTurn = null;
        boolean any = false;
        for (TracingConfig config : configs) {
            if (config == null) {
                continue;
            }
            any = true;
            if (config.apiKey() != null) {
                apiKey = config.apiKey();
            }
            if (config.includeTaskAndTurnSpans() != null) {
                includeTaskAndTurn = config.includeTaskAndTurnSpans();
            }
        }
        if (!any || (apiKey == null && includeTaskAndTurn == null)) {
            return null;
        }
        return new TracingConfig(apiKey, includeTaskAndTurn);
    }
}
