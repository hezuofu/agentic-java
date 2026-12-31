package io.agenticbox.log;

/**
 * Sensitive-data aware logging helpers, mirroring the {@code logToolAction*}/
 * {@code logModelAction*}/{@code logModelAndToolAction*} functions in {@code src/logger.ts}.
 *
 * <p>When the relevant {@code dontLog*} flag is on, the error and the extra details are dropped
 * and only its JavaScript {@code typeof} survives; otherwise everything is forwarded verbatim.</p>
 */
public final class SensitiveLogging {
    private SensitiveLogging() {}

    /** Logs a tool error, redacting when tool data must not be logged. */
    public static void logToolActionError(Log target, String message, Object error, Object... details) {
        log(target, Level.ERROR, target.dontLogToolData(), message, error, details);
    }

    /** Logs a model error, redacting when model data must not be logged. */
    public static void logModelActionError(Log target, String message, Object error, Object... details) {
        log(target, Level.ERROR, target.dontLogModelData(), message, error, details);
    }

    /** Logs a tool warning, redacting when tool data must not be logged. */
    public static void logToolActionWarning(Log target, String message, Object error, Object... details) {
        log(target, Level.WARN, target.dontLogToolData(), message, error, details);
    }

    /** Logs a tool debug line, redacting when tool data must not be logged. */
    public static void logToolActionDebug(Log target, String message, Object error, Object... details) {
        log(target, Level.DEBUG, target.dontLogToolData(), message, error, details);
    }

    /** Logs an error touching both model and tool data; redacts if either flag is on. */
    public static void logModelAndToolActionError(Log target, String message, Object error,
                                                  Object... details) {
        log(target, Level.ERROR, target.dontLogModelData() || target.dontLogToolData(),
                message, error, details);
    }

    /** Logs a warning touching both model and tool data; redacts if either flag is on. */
    public static void logModelAndToolActionWarning(Log target, String message, Object error,
                                                    Object... details) {
        log(target, Level.WARN, target.dontLogModelData() || target.dontLogToolData(),
                message, error, details);
    }

    /** Logs a debug line touching both model and tool data; redacts if either flag is on. */
    public static void logModelAndToolActionDebug(Log target, String message, Object error,
                                                  Object... details) {
        log(target, Level.DEBUG, target.dontLogModelData() || target.dontLogToolData(),
                message, error, details);
    }

    private enum Level { DEBUG, WARN, ERROR }

    private static void log(Log target, Level level, boolean redact, String message, Object error,
                            Object... details) {
        if (target == null) {
            return;
        }
        if (redact) {
            dispatch(target, level, message, Loggers.getSafeErrorType(error));
            return;
        }
        Object[] args = new Object[(details == null ? 0 : details.length) + 1];
        args[0] = error;
        if (details != null) {
            System.arraycopy(details, 0, args, 1, details.length);
        }
        dispatch(target, level, message, args);
    }

    private static void dispatch(Log target, Level level, String message, Object... args) {
        switch (level) {
            case DEBUG -> target.debug(message, args);
            case WARN -> target.warn(message, args);
            case ERROR -> target.error(message, args);
        }
    }
}
