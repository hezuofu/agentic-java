package io.agenticbox.utils;

import java.net.http.HttpHeaders;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

/**
 * Fetch-header reader mirroring {@code getFetchHeaderReader} in
 * {@code src/utils/retryHeaders.ts}.
 *
 * <p>The TypeScript helper recognizes a Fetch {@code Headers} instance (or an object carrying
 * the {@code [object Headers]} toString tag) and returns a {@code (name) => string | undefined}
 * reader so a custom fetch's header object is never mistaken for retry advice. The JVM analog
 * is {@link java.net.http.HttpHeaders} and {@code Map}-backed header containers, which are
 * converted to a {@code Function<String, String>} reader returning the first value (or
 * {@code null} when absent).
 */
public final class FetchHeaders {
    private FetchHeaders() {}

    /** Returns a header reader for {@code value}, or {@code null} when it is not a header container. */
    public static Function<String, String> getFetchHeaderReader(Object value) {
        if (value instanceof HttpHeaders headers) {
            return name -> headers.firstValue(name).orElse(null);
        }
        if (value instanceof Map<?, ?> map) {
            Object sample = map.values().stream().findFirst().orElse(null);
            if (sample instanceof List<?>) {
                return name -> {
                    Object values = map.get(name);
                    if (values instanceof List<?> list && !list.isEmpty()) {
                        Object head = list.get(0);
                        return head == null ? null : head.toString();
                    }
                    return null;
                };
            }
            return name -> {
                Object header = map.get(name);
                return header == null ? null : header.toString();
            };
        }
        return null;
    }

    /** Reads a single header value, returning {@code null} when absent or not header-like. */
    public static String getHeader(Object value, String name) {
        Function<String, String> reader = getFetchHeaderReader(value);
        return reader == null ? null : reader.apply(name);
    }
}
