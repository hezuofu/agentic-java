package io.agenticbox.log;

import java.util.StringJoiner;

/**
 * Logger factory and the {@code getSafeErrorType} helper from {@code src/logger.ts}.
 */
public final class Loggers {

    /** Mirrors {@code export const logger = getLogger('openai-agents:core')}. */
    public static final Log LOGGER = getLogger("openai-agents:core");

    /** The default namespace, matching {@code getLogger(namespace = 'openai-agents')}. */
    public static final String DEFAULT_NAMESPACE = "openai-agents";

    private Loggers() {}

    /** Returns a logger bound to the given namespace. */
    public static Log getLogger(String namespace) {
        return new SystemLog(namespace == null || namespace.isEmpty() ? DEFAULT_NAMESPACE : namespace);
    }

    /** Returns the default logger. */
    public static Log getLogger() {
        return getLogger(DEFAULT_NAMESPACE);
    }

    /**
     * Port of {@code getSafeErrorType}: the JavaScript {@code typeof} of a value, used so a
     * redacted log line still says what kind of error it hid.
     */
    public static String getSafeErrorType(Object error) {
        if (error instanceof String) {
            return "string";
        }
        if (error instanceof Boolean) {
            return "boolean";
        }
        if (error instanceof Integer || error instanceof Long || error instanceof Short
                || error instanceof Byte || error instanceof Double || error instanceof Float) {
            return "number";
        }
        if (error instanceof Runnable || error instanceof java.util.function.Supplier<?>
                || error instanceof java.util.function.Function<?, ?>) {
            return "function";
        }
        // Everything else, including null, is "object" in JavaScript.
        return "object";
    }

    /** {@link Log} backed by {@link System.Logger}, giving slf4j/JUL/Log4j2 routing for free. */
    static final class SystemLog implements Log {
        private final String namespace;
        private final System.Logger delegate;

        SystemLog(String namespace) {
            this.namespace = namespace;
            this.delegate = System.getLogger(namespace);
        }

        @Override
        public String namespace() {
            return namespace;
        }

        @Override
        public void debug(String message, Object... args) {
            log(System.Logger.Level.DEBUG, message, args);
        }

        @Override
        public void error(String message, Object... args) {
            log(System.Logger.Level.ERROR, message, args);
        }

        @Override
        public void warn(String message, Object... args) {
            log(System.Logger.Level.WARNING, message, args);
        }

        private void log(System.Logger.Level level, String message, Object... args) {
            if (!delegate.isLoggable(level)) {
                return;
            }
            delegate.log(level, render(message, args));
        }

        /**
         * Appends the extra arguments the way {@code console.error(message, ...args)} prints them.
         * Exceptions keep their stack trace by being passed through as the throwable argument.
         */
        private static String render(String message, Object... args) {
            if (args == null || args.length == 0) {
                return message;
            }
            StringJoiner joiner = new StringJoiner(" ");
            joiner.add(message == null ? "null" : message);
            for (Object arg : args) {
                if (arg instanceof Throwable error) {
                    java.io.StringWriter writer = new java.io.StringWriter();
                    error.printStackTrace(new java.io.PrintWriter(writer));
                    joiner.add(writer.toString().trim());
                } else {
                    joiner.add(String.valueOf(arg));
                }
            }
            return joiner.toString();
        }
    }
}
