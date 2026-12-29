package io.agenticbox.utils;

import java.util.Objects;

/**
 * Base64 codec shim mirroring {@code src/utils/base64.ts}.
 *
 * <p>Java's {@link java.util.Base64} covers both Node and JVM environments, so the
 * dual-API {@code encodeUint8ArrayToBase64}/{@code decodeBase64ToUint8Array} pair maps
 * directly onto {@code byte[]}. Invalid input throws {@link IllegalArgumentException}
 * (the Java analog of the TypeScript {@code TypeError('Invalid base64 string.')}).
 */
public final class Base64 {
    private Base64() {}

    /** Encodes raw bytes into a standard (padded) base64 string. */
    public static String encodeUint8ArrayToBase64(byte[] data) {
        Objects.requireNonNull(data, "data");
        return java.util.Base64.getEncoder().encodeToString(data);
    }

    /** Decodes a standard base64 string back into raw bytes. */
    public static byte[] decodeBase64ToUint8Array(String value) {
        Objects.requireNonNull(value, "value");
        return java.util.Base64.getDecoder().decode(value);
    }
}
