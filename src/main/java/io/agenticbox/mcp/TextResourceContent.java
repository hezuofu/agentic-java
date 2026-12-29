package io.agenticbox.mcp;

import java.util.Map;
import java.util.Objects;

/** Text resource content returned by {@code resources/read}. */
public record TextResourceContent(String uri, String mimeType, String text, Map<String, Object> meta)
        implements MCPResourceContent {
    public TextResourceContent {
        Objects.requireNonNull(uri, "uri");
    }
}
