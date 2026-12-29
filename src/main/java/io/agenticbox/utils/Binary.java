package io.agenticbox.utils;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;

/**
 * Binary serialization helpers mirroring {@code src/utils/binary.ts}.
 *
 * <p>{@code byte[]} is the JVM analog of {@code ArrayBuffer}/{@code Uint8Array} and is
 * serialized as {@code {__type: 'ArrayBuffer', data: <base64>}}. Serialized Buffer
 * snapshots ({@code {type: 'Buffer', data: number[]}}) are normalized to the same
 * {@code {__type: 'Buffer', data: <base64>}} envelope.
 */
public final class Binary {
    private Binary() {}

    /** Serializes raw bytes into the {@code {__type, data}} wire envelope. */
    public static JsonNode serializeBinary(byte[] value) {
        if (value == null) {
            return null;
        }
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("__type", "ArrayBuffer");
        node.put("data", Base64.encodeUint8ArrayToBase64(value));
        return node;
    }

    /** Serializes a serialized Buffer snapshot into the {@code {__type: 'Buffer'}} envelope. */
    public static JsonNode serializeSerializedBuffer(JsonNode snapshot) {
        if (!SmartString.isSerializedBufferSnapshot(snapshot)) {
            return null;
        }
        ObjectNode node = JsonNodeFactory.instance.objectNode();
        node.put("__type", "Buffer");
        node.put("data", Base64.encodeUint8ArrayToBase64(toBytes(snapshot)));
        return node;
    }

    /** Converts raw bytes or a serialized Buffer snapshot back into raw bytes. */
    public static byte[] toBytes(Object value) {
        if (value == null) {
            return null;
        }
        if (value instanceof byte[] bytes) {
            return bytes;
        }
        if (value instanceof JsonNode node) {
            return toBytes(node);
        }
        return null;
    }

    private static byte[] toBytes(JsonNode value) {
        if (value == null || value.isNull()) {
            return null;
        }
        if (SmartString.isSerializedBufferSnapshot(value)) {
            JsonNode data = value.get("data");
            byte[] out = new byte[data.size()];
            for (int i = 0; i < data.size(); i++) {
                out[i] = (byte) data.get(i).asInt();
            }
            return out;
        }
        if (value.isBinary()) {
            try {
                return value.binaryValue();
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }
}
