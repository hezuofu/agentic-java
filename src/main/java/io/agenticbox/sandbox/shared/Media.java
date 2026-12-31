package io.agenticbox.sandbox.shared;

import io.agenticbox.error.UserError;
import io.agenticbox.types.protocol.ToolOutputImage;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Locale;
import java.util.regex.Pattern;

/**
 * Image sniffing and byte normalisation for {@code view_image}, mirroring
 * {@code src/sandbox/shared/media.ts}.
 *
 * <p>Detection is magic-number based, never extension based, except for SVG: an SVG document can
 * be preceded by whitespace, a BOM or an XML declaration, so the first 512 characters are
 * inspected textually and a {@code .svg}/{@code .svgz} path is the last-resort fallback.</p>
 */
public final class Media {
    private Media() {}

    /** The {@code view_image} upload ceiling: 10 MB. */
    public static final int MAX_VIEW_IMAGE_BYTES = 10 * 1024 * 1024;

    private static final byte[] PNG_SIGNATURE = {
            (byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
    private static final byte[] JPEG_SIGNATURE = {(byte) 0xff, (byte) 0xd8, (byte) 0xff};
    private static final byte[][] TIFF_SIGNATURES = {
            {(byte) 0x49, (byte) 0x49, 0x2a, 0x00},
            {(byte) 0x4d, (byte) 0x4d, 0x00, 0x2a},
            {(byte) 0x49, (byte) 0x49, (byte) 0x2b, 0x00},
            {(byte) 0x4d, (byte) 0x4d, (byte) 0x00, (byte) 0x2b}};

    private static final Pattern XML_SVG =
            Pattern.compile("^<\\?xml[\\s\\S]*<svg", Pattern.CASE_INSENSITIVE);

    /** Throws when {@code byteLength} exceeds {@link #MAX_VIEW_IMAGE_BYTES}. */
    public static void assertViewImageByteLength(String path, int byteLength) {
        if (byteLength > MAX_VIEW_IMAGE_BYTES) {
            throw new UserError("Image file exceeds the 10 MB limit: " + path);
        }
    }

    /** Sniffs the media type, then builds the model-visible image output. */
    public static ToolOutputImage imageOutputFromBytes(String path, byte[] bytes) {
        byte[] safe = bytes == null ? new byte[0] : bytes;
        assertViewImageByteLength(path, safe.length);
        String mediaType = sniffImageMediaType(safe, path);
        if (mediaType == null) {
            throw new UserError("Unsupported image format for view_image: " + path);
        }
        return new ToolOutputImage(safe, mediaType);
    }

    /**
     * Returns the image media type of {@code bytes}, or {@code null} when the payload is not a
     * recognised image. {@code path} is only consulted for the SVG fallback.
     */
    public static String sniffImageMediaType(byte[] bytes, String path) {
        byte[] safe = bytes == null ? new byte[0] : bytes;
        if (matchesBytes(safe, 0, PNG_SIGNATURE)) {
            return "image/png";
        }
        if (matchesBytes(safe, 0, JPEG_SIGNATURE)) {
            return "image/jpeg";
        }
        if (matchesAscii(safe, 0, "GIF87a") || matchesAscii(safe, 0, "GIF89a")) {
            return "image/gif";
        }
        if (matchesAscii(safe, 0, "RIFF") && matchesAscii(safe, 8, "WEBP")) {
            return "image/webp";
        }
        if (matchesAscii(safe, 0, "BM")) {
            return "image/bmp";
        }
        for (byte[] signature : TIFF_SIGNATURES) {
            if (matchesBytes(safe, 0, signature)) {
                return "image/tiff";
            }
        }
        if (looksLikeSvg(safe)) {
            return "image/svg+xml";
        }
        return svgMediaTypeFromPath(path);
    }

    /**
     * Normalises the shapes a caller may hand over into bytes: {@code byte[]}, a
     * {@link ByteBuffer}, a {@link String} (UTF-8), or {@code null} for empty.
     */
    public static byte[] toBytes(Object value) {
        if (value == null) {
            return new byte[0];
        }
        if (value instanceof byte[] bytes) {
            return Arrays.copyOf(bytes, bytes.length);
        }
        if (value instanceof ByteBuffer buffer) {
            ByteBuffer duplicate = buffer.duplicate();
            byte[] bytes = new byte[duplicate.remaining()];
            duplicate.get(bytes);
            return bytes;
        }
        if (value instanceof java.io.InputStream stream) {
            try {
                return stream.readAllBytes();
            } catch (java.io.IOException error) {
                throw new UserError("Failed to read image bytes: " + error.getMessage());
            }
        }
        if (value instanceof String text) {
            return text.getBytes(StandardCharsets.UTF_8);
        }
        throw new UserError("Unsupported image payload type: "
                + value.getClass().getSimpleName());
    }

    private static boolean matchesAscii(byte[] bytes, int offset, String expected) {
        byte[] expectedBytes = expected.getBytes(StandardCharsets.US_ASCII);
        if (offset < 0 || offset + expectedBytes.length > bytes.length) {
            return false;
        }
        for (int index = 0; index < expectedBytes.length; index++) {
            if (bytes[offset + index] != expectedBytes[index]) {
                return false;
            }
        }
        return true;
    }

    private static boolean matchesBytes(byte[] bytes, int offset, byte[] expected) {
        if (offset < 0 || offset + expected.length > bytes.length) {
            return false;
        }
        for (int index = 0; index < expected.length; index++) {
            if (bytes[offset + index] != expected[index]) {
                return false;
            }
        }
        return true;
    }

    private static boolean looksLikeSvg(byte[] bytes) {
        int length = Math.min(bytes.length, 512);
        String prefix = new String(bytes, 0, length, StandardCharsets.UTF_8)
                .strip()
                .toLowerCase(Locale.ROOT);
        return prefix.startsWith("<svg") || XML_SVG.matcher(prefix).find();
    }

    private static String svgMediaTypeFromPath(String path) {
        if (path == null) {
            return null;
        }
        String lowerPath = path.strip().toLowerCase(Locale.ROOT);
        if (lowerPath.endsWith(".svg") || lowerPath.endsWith(".svgz")) {
            return "image/svg+xml";
        }
        return null;
    }
}
