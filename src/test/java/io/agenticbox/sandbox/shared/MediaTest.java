package io.agenticbox.sandbox.shared;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.agenticbox.error.UserError;
import io.agenticbox.types.protocol.ToolOutputImage;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** Ports the {@code view_image} media sniffing from {@code src/sandbox/shared/media.ts}. */
class MediaTest {

    private static byte[] ascii(String text) {
        return text.getBytes(StandardCharsets.UTF_8);
    }

    @Test
    void pngAndJpegAreDetectedByMagicBytes() {
        byte[] png = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a, 0, 0};
        assertEquals("image/png", Media.sniffImageMediaType(png, "a.bin"));
        byte[] jpeg = {(byte) 0xff, (byte) 0xd8, (byte) 0xff, 0x00};
        assertEquals("image/jpeg", Media.sniffImageMediaType(jpeg, null));
    }

    @Test
    void gifWebpAndBmpAreDetected() {
        assertEquals("image/gif", Media.sniffImageMediaType(ascii("GIF89a...."), null));
        assertEquals("image/gif", Media.sniffImageMediaType(ascii("GIF87a...."), null));
        assertEquals("image/webp",
                Media.sniffImageMediaType(ascii("RIFF____WEBPVP8 "), null));
        assertEquals("image/bmp", Media.sniffImageMediaType(ascii("BM000000"), null));
    }

    @Test
    void tiffSignaturesCoverBothEndiansAndBigTiff() {
        assertEquals("image/tiff",
                Media.sniffImageMediaType(new byte[] {0x49, 0x49, 0x2a, 0x00}, null));
        assertEquals("image/tiff",
                Media.sniffImageMediaType(new byte[] {0x4d, 0x4d, 0x00, 0x2b}, null));
    }

    @Test
    void svgIsRecognisedFromContentOrExtension() {
        assertEquals("image/svg+xml", Media.sniffImageMediaType(ascii("<svg xmlns=\"...\">"), null));
        assertEquals("image/svg+xml",
                Media.sniffImageMediaType(ascii("<?xml version=\"1.0\"?><svg></svg>"), null));
        assertEquals("image/svg+xml", Media.sniffImageMediaType(ascii("not an image"), "ICON.SVG"));
        assertEquals("image/svg+xml", Media.sniffImageMediaType(ascii("x"), "a.svgz"));
    }

    @Test
    void unknownPayloadsReturnNull() {
        assertNull(Media.sniffImageMediaType(ascii("hello world"), "a.png".replace(".png", ".txt")));
        assertNull(Media.sniffImageMediaType(null, null));
    }

    @Test
    void imageOutputCarriesTheSniffedType() {
        byte[] png = {(byte) 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a};
        ToolOutputImage image = Media.imageOutputFromBytes("/tmp/a.png", png);
        assertEquals("image/png", image.mediaType());
        assertEquals("image", image.type());
        assertEquals(png.length, image.byteLength());
    }

    @Test
    void unsupportedFormatsAreRejected() {
        UserError error = assertThrows(UserError.class,
                () -> Media.imageOutputFromBytes("/tmp/a.txt", ascii("plain text")));
        assertEquals("Unsupported image format for view_image: /tmp/a.txt", error.getMessage());
    }

    @Test
    void oversizedImagesAreRejectedBeforeSniffing() {
        byte[] huge = new byte[Media.MAX_VIEW_IMAGE_BYTES + 1];
        UserError error = assertThrows(UserError.class,
                () -> Media.assertViewImageByteLength("/tmp/big.png", huge.length));
        assertEquals("Image file exceeds the 10 MB limit: /tmp/big.png", error.getMessage());
    }

    @Test
    void bytesNormaliseFromStringsBuffersAndNull() {
        assertEquals(0, Media.toBytes(null).length);
        assertEquals("hi", new String(Media.toBytes("hi"), StandardCharsets.UTF_8));
        byte[] copy = Media.toBytes(new byte[] {1, 2, 3});
        assertEquals(3, copy.length);
        ByteBuffer buffer = ByteBuffer.wrap(new byte[] {7, 8});
        assertEquals(2, Media.toBytes(buffer).length);
        assertThrows(UserError.class, () -> Media.toBytes(42));
    }

    @Test
    void imageRoundTripsThroughJson() {
        ToolOutputImage image = new ToolOutputImage(new byte[] {1, 2, 3}, "image/png");
        ToolOutputImage parsed = ToolOutputImage.fromJson(image.toJson());
        assertEquals(image.mediaType(), parsed.mediaType());
        assertEquals(3, parsed.byteLength());
    }
}
