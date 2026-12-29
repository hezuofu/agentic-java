package io.agenticbox.utils;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import org.junit.jupiter.api.Test;

class Base64BinarySmartStringTest {

    @Test
    void base64RoundTrip() {
        byte[] raw = new byte[]{0, 1, 2, (byte) 0xfe, (byte) 0xff};
        String encoded = Base64.encodeUint8ArrayToBase64(raw);
        assertArrayEquals(raw, Base64.decodeBase64ToUint8Array(encoded));
        assertEquals("AAEC/v8=", encoded);
    }

    @Test
    void base64Empty() {
        assertEquals("", Base64.encodeUint8ArrayToBase64(new byte[0]));
        assertArrayEquals(new byte[0], Base64.decodeBase64ToUint8Array(""));
    }

    @Test
    void base64InvalidThrows() {
        assertThrows(IllegalArgumentException.class,
                () -> Base64.decodeBase64ToUint8Array("not-base64!"));
    }

    @Test
    void serializeBinaryWritesEnvelope() {
        JsonNode envelope = Binary.serializeBinary(new byte[]{1, 2, 3});
        assertTrue(envelope.isObject());
        assertEquals("ArrayBuffer", envelope.get("__type").asText());
        assertEquals("AQID", envelope.get("data").asText());
    }

    @Test
    void serializeSerializedBufferNormalizesToBuffer() {
        JsonNodeFactory f = JsonNodeFactory.instance;
        var snapshot = f.objectNode();
        snapshot.put("type", "Buffer");
        var data = snapshot.putArray("data");
        data.add(1);
        data.add(2);

        JsonNode envelope = Binary.serializeSerializedBuffer(snapshot);
        assertEquals("Buffer", envelope.get("__type").asText());
        assertEquals("AQI=", envelope.get("data").asText());
        assertNull(Binary.serializeSerializedBuffer(f.objectNode()));
    }

    @Test
    void toBytesReadsBufferSnapshot() {
        JsonNodeFactory f = JsonNodeFactory.instance;
        var snapshot = f.objectNode();
        snapshot.put("type", "Buffer");
        var data = snapshot.putArray("data");
        data.add(255);
        data.add(0);
        assertArrayEquals(new byte[]{(byte) 0xff, 0}, Binary.toBytes(snapshot));
        assertArrayEquals(new byte[]{5, 6}, Binary.toBytes(new byte[]{5, 6}));
        assertNull(Binary.toBytes("nope"));
        assertNull(Binary.toBytes(null));
    }

    @Test
    void toSmartStringFormatsBytePreview() {
        assertEquals("null", SmartString.toSmartString(null));
        assertEquals("hello", SmartString.toSmartString("hello"));
        assertEquals("[byte array (0 bytes)]", SmartString.toSmartString(new byte[0]));
        assertEquals("[byte array 0x01 0x02 (2 bytes)]",
                SmartString.toSmartString(new byte[]{1, 2}));
        assertEquals("[byte array 0x01 0x02 0x03 (3 bytes)]",
                SmartString.formatByteArray(new byte[]{1, 2, 3}));
    }

    @Test
    void toSmartStringRendersJson() {
        assertEquals("{\"a\":1}", SmartString.toSmartString(JsonNodeFactory.instance.objectNode().put("a", 1)));
        assertTrue(SmartString.toSmartString(java.util.Map.of("k", "v")).contains("\"k\""));
        assertEquals("42", SmartString.toSmartString(42));
    }

    @Test
    void bufferSnapshotGuard() {
        JsonNodeFactory f = JsonNodeFactory.instance;
        var snapshot = f.objectNode();
        snapshot.put("type", "Buffer");
        snapshot.putArray("data");
        assertTrue(SmartString.isSerializedBufferSnapshot(snapshot));
        assertFalse(SmartString.isSerializedBufferSnapshot(f.objectNode().put("type", "Buffer")));
        assertFalse(SmartString.isSerializedBufferSnapshot(f.objectNode().put("type", "NotBuffer")));
        assertFalse(SmartString.isSerializedBufferSnapshot(null));
    }
}
