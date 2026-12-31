package io.agenticbox.run;

/**
 * Controls how a nested agent-tool run reconciles context when resuming from serialized state,
 * mirroring {@code AgentToolResumeStateOptions} in TypeScript.
 *
 * <p>{@link ContextStrategy#MERGE} keeps the caller context and merges approval state,
 * {@link ContextStrategy#REPLACE} takes the configured run context, and
 * {@link ContextStrategy#PREFER_SERIALIZED} keeps whatever context the restored state carries.
 * In this port the caller context is supplied by the outer run rather than serialized into the
 * checkpoint, so all strategies resolve to the outer run's effective context; the option is
 * validated and retained for API parity.</p>
 */
public record AgentToolResumeStateOptions(ContextStrategy contextStrategy) {
    public enum ContextStrategy { MERGE, REPLACE, PREFER_SERIALIZED }

    public AgentToolResumeStateOptions {
        contextStrategy = contextStrategy == null ? ContextStrategy.MERGE : contextStrategy;
    }

    public AgentToolResumeStateOptions() {
        this(ContextStrategy.MERGE);
    }

    public static AgentToolResumeStateOptions defaults() {
        return new AgentToolResumeStateOptions();
    }

    /** Parses the TypeScript spelling ({@code merge}, {@code replace}, {@code preferSerialized}). */
    public static ContextStrategy parseStrategy(String value) {
        if (value == null || value.isBlank()) return ContextStrategy.MERGE;
        return switch (value) {
            case "merge" -> ContextStrategy.MERGE;
            case "replace" -> ContextStrategy.REPLACE;
            case "preferSerialized" -> ContextStrategy.PREFER_SERIALIZED;
            default -> throw new IllegalArgumentException(
                    "contextStrategy must be merge, replace or preferSerialized");
        };
    }
}
