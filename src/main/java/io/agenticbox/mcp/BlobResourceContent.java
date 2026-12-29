package io.agenticbox.mcp;

import java.util.Map;
import java.util.Objects;

/** Base64-encoded binary resource content returned by {@code resources/read}. */
public record BlobResourceContent(String uri, String mimeType, String blob, Map<String, Object> meta)
        implements MCPResourceContent {
    public BlobResourceContent {
        Objects.requireNonNull(uri, "uri");
    }
}
