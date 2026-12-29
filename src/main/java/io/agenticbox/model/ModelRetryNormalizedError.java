package io.agenticbox.model;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CancellationException;

/**
 * Normalized facts about a failed model attempt extracted from the thrown error,
 * its cause chain, and provider advice.
 *
 * <p>Mirrors the TypeScript {@code ModelRetryNormalizedError}. Extraction walks the
 * {@link Throwable#getCause()} chain and understands common transport exception names,
 * error codes, HTTP status fields, and {@code retry-after} / {@code retry-after-ms} headers.
 */
public record ModelRetryNormalizedError(
        Integer statusCode,
        Long retryAfterMs,
        String errorCode,
        boolean isNetworkError,
        boolean isAbort) {

    private static final String[] NETWORK_CODES = {
        "ECONNABORTED", "ECONNREFUSED", "ECONNRESET", "EHOSTUNREACH", "ENETUNREACH",
        "ENOTFOUND", "EAI_AGAIN", "EPIPE", "ETIMEDOUT", "UND_ERR_CONNECT_TIMEOUT",
        "connection_closed_before_opening", "connection_closed_before_terminal_response_event",
        "socket_not_open"
    };

    private static final String[] NETWORK_NAMES = {
        "APIConnectionError", "APIConnectionTimeoutError", "FetchError"
    };

    private static final String[] NETWORK_MESSAGES = {
        "fetch failed", "network error", "connection error", "socket hang up", "connection reset"
    };

    private static final DateTimeFormatter[] HTTP_DATE_FORMATS = {
        DateTimeFormatter.RFC_1123_DATE_TIME,
        DateTimeFormatter.ofPattern("EEEE, dd-MMM-yy HH:mm:ss zzz", Locale.US),
        DateTimeFormatter.ofPattern("EEE MMM d HH:mm:ss yyyy", Locale.US),
    };

    public ModelRetryNormalizedError {
        if (statusCode != null && statusCode < 0) {
            throw new IllegalArgumentException("statusCode must be non-negative");
        }
        if (retryAfterMs != null && retryAfterMs < 0) {
            throw new IllegalArgumentException("retryAfterMs must be non-negative");
        }
    }

    /** Factory that preserves the supplied values (does not extract from an exception). */
    public static ModelRetryNormalizedError of(
            Integer statusCode, Long retryAfterMs, String errorCode,
            boolean isNetworkError, boolean isAbort) {
        return new ModelRetryNormalizedError(statusCode, retryAfterMs, errorCode, isNetworkError, isAbort);
    }

    /**
     * Extracts normalized facts from a thrown error, walking its cause chain.
     * A signal abort may be folded in by {@code withAbortSignal(boolean)}.
     */
    public static ModelRetryNormalizedError extract(Throwable error) {
        Integer statusCode = null;
        Long retryAfterMs = null;
        String errorCode = null;
        boolean isNetwork = false;
        boolean isAbort = false;
        boolean timeoutFailure = hasTimeoutCause(error);
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (statusCode == null) {
                statusCode = readInt(current, "statusCode", "status");
            }
            if (errorCode == null) {
                errorCode = readString(current, "code", "errorCode");
            }
            if (retryAfterMs == null) {
                retryAfterMs = extractRetryAfterMs(current);
            }
            isNetwork = isNetwork || isNetworkLike(current);
            if (!timeoutFailure) isAbort = isAbort || isAbortLike(current);
        }
        return new ModelRetryNormalizedError(statusCode, retryAfterMs, errorCode, isNetwork, isAbort);
    }

    /** Returns a copy whose {@code isAbort} flag reflects a signal abort. */
    public ModelRetryNormalizedError withAbortSignal(boolean signalAborted) {
        return isAbort() || signalAborted
                ? new ModelRetryNormalizedError(statusCode, retryAfterMs, errorCode, isNetworkError, true)
                : this;
    }

    // ---------------------------------------------------------------------
    // Classification
    // ---------------------------------------------------------------------

    private static boolean hasTimeoutCause(Throwable error) {
        for (Throwable current = error; current != null; current = current.getCause()) {
            if (current instanceof io.agenticbox.error.ModelTimeoutException) return true;
        }
        return false;
    }

    private static boolean isAbortLike(Throwable t) {
        if (t instanceof CancellationException || t instanceof InterruptedException) {
            return true;
        }
        String name = t.getClass().getSimpleName();
        if (name.contains("Abort") || name.equals("CancellationException")) {
            return true;
        }
        String message = message(t);
        if (message.contains("aborted") || message.contains("operation was aborted")) {
            return true;
        }
        String code = readString(t, "code", "errorCode");
        return "AbortError".equals(code);
    }

    private static boolean isNetworkLike(Throwable t) {
        String name = t.getClass().getSimpleName();
        if (name.equals("ConnectException") || name.equals("SocketTimeoutException")
                || name.equals("UnknownHostException") || name.equals("NoRouteToHostException")
                || name.equals("PortUnreachableException")) {
            return true;
        }
        for (String networkName : NETWORK_NAMES) {
            if (networkName.equals(name)) {
                return true;
            }
        }
        String code = readString(t, "code", "errorCode");
        if (code != null) {
            for (String networkCode : NETWORK_CODES) {
                if (networkCode.equalsIgnoreCase(code)) {
                    return true;
                }
            }
        }
        String message = message(t).toLowerCase(Locale.ROOT);
        for (String pattern : NETWORK_MESSAGES) {
            if (message.contains(pattern)) {
                return true;
            }
        }
        return message.equals("terminated");
    }

    private static String message(Throwable t) {
        return t.getMessage() == null ? "" : t.getMessage();
    }

    // ---------------------------------------------------------------------
    // retry-after extraction
    // ---------------------------------------------------------------------

    static Long extractRetryAfterMs(Throwable t) {
        Map<String, String> headers = extractHeaders(t);
        if (headers == null) {
            return null;
        }
        String retryAfterMs = getHeader(headers, "retry-after-ms");
        if (retryAfterMs != null) {
            try {
                long parsed = Long.parseLong(retryAfterMs.trim());
                if (parsed >= 0) {
                    return parsed;
                }
            } catch (NumberFormatException ignore) {
                // fall through to retry-after
            }
        }
        String retryAfter = getHeader(headers, "retry-after");
        if (retryAfter == null || retryAfter.isBlank()) {
            return null;
        }
        return parseRetryAfterDateOrSeconds(retryAfter);
    }

    static Long parseRetryAfterDateOrSeconds(String value) {
        String trimmed = value.trim();
        try {
            long seconds = Long.parseLong(trimmed);
            if (seconds >= 0) {
                return Math.round(seconds * 1000.0);
            }
        } catch (NumberFormatException ignore) {
            // not plain seconds
        }
        for (DateTimeFormatter format : HTTP_DATE_FORMATS) {
            try {
                ZonedDateTime parsed = ZonedDateTime.parse(trimmed, format);
                long delayMs = Duration.between(Instant.now(), parsed.toInstant()).toMillis();
                return delayMs > 0 ? delayMs : null;
            } catch (DateTimeParseException ignore) {
                // try next format
            }
        }
        return null;
    }

    static String getHeader(Map<String, String> headers, String key) {
        for (Map.Entry<String, String> entry : headers.entrySet()) {
            if (entry.getKey() != null && entry.getKey().equalsIgnoreCase(key)) {
                return entry.getValue();
            }
        }
        return null;
    }

    static Map<String, String> extractHeaders(Throwable t) {
        Object headersObj = readField(t, "headers", "responseHeaders");
        if (headersObj instanceof Map<?, ?> map) {
            return toStringMap(map);
        }
        Object response = readField(t, "response");
        if (response != null) {
            Object responseHeaders = readField(response, "headers");
            if (responseHeaders instanceof Map<?, ?> map) {
                return toStringMap(map);
            }
        }
        return null;
    }

    private static Map<String, String> toStringMap(Map<?, ?> raw) {
        Map<String, String> result = new LinkedHashMap<>();
        for (Map.Entry<?, ?> entry : raw.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            Object value = entry.getValue();
            if (value instanceof List<?> list && !list.isEmpty()) {
                result.put(entry.getKey().toString(), list.get(0).toString());
            } else if (!(value instanceof List<?>)) {
                result.put(entry.getKey().toString(), value.toString());
            }
        }
        return result;
    }

    // ---------------------------------------------------------------------
    // Reflection helpers
    // ---------------------------------------------------------------------

    private static Object readField(Object target, String... names) {
        for (String name : names) {
            Field field = findField(target.getClass(), name);
            if (field == null) {
                continue;
            }
            try {
                field.setAccessible(true);
                Object value = field.get(target);
                if (value != null) {
                    return value;
                }
            } catch (Exception ignore) {
                // try next name
            }
        }
        return null;
    }

    private static Field findField(Class<?> type, String name) {
        for (Class<?> current = type; current != null && current != Object.class; current = current.getSuperclass()) {
            try {
                return current.getDeclaredField(name);
            } catch (NoSuchFieldException ignore) {
                // walk up
            }
        }
        return null;
    }

    private static Integer readInt(Object target, String... names) {
        Object value = readField(target, names);
        if (value instanceof Number number) {
            return number.intValue();
        }
        for (String name : names) {
            try {
                Method method = target.getClass().getMethod(name);
                Object result = method.invoke(target);
                if (result instanceof Number number) {
                    return number.intValue();
                }
            } catch (Exception ignore) {
                // try next name
            }
        }
        return null;
    }

    private static String readString(Object target, String... names) {
        Object value = readField(target, names);
        if (value instanceof String string && !string.isEmpty()) {
            return string;
        }
        for (String name : names) {
            try {
                Method method = target.getClass().getMethod(name);
                Object result = method.invoke(target);
                if (result instanceof String string && !string.isEmpty()) {
                    return string;
                }
            } catch (Exception ignore) {
                // try next name
            }
        }
        return null;
    }
}
