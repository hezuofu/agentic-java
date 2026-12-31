package io.agenticbox.mcp;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Ports the MCP resource payload shapes from {@code src/mcp.ts}. */
class MCPResourcesTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode json(String text) {
        try {
            return JSON.readTree(text);
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    @Test
    void listResourcesReadsResourcesAndCursor() {
        MCPListResourcesResult result = MCPListResourcesResult.fromJson(json("""
                {"resources":[
                  {"uri":"file:///a","name":"a","mimeType":"text/plain","size":12},
                  {"name":"no-uri"},
                  {"uri":"file:///b"}
                ],"nextCursor":"page-2"}
                """));
        assertEquals(2, result.resources().size());
        assertEquals("file:///a", result.resources().get(0).uri());
        assertEquals(12L, result.resources().get(0).size());
        assertEquals("page-2", result.nextCursor());
        assertTrue(result.hasMore());
    }

    @Test
    void listResourcesToleratesAnEmptyBody() {
        MCPListResourcesResult result = MCPListResourcesResult.fromJson(null);
        assertTrue(result.resources().isEmpty());
        assertNull(result.nextCursor());
        assertFalse(result.hasMore());
    }

    @Test
    void resourceTemplatesAreReadFromTheirOwnKey() {
        MCPListResourceTemplatesResult result = MCPListResourceTemplatesResult.fromJson(
                json("{\"resourceTemplates\":[{\"uriTemplate\":\"file:///{path}\",\"name\":\"t\"}]}"));
        assertEquals(1, result.resourceTemplates().size());
        assertEquals("file:///{path}", result.resourceTemplates().get(0).uriTemplate());
        assertFalse(result.hasMore());
    }

    @Test
    void readResourceSplitsTextAndBlobContents() {
        MCPReadResourceResult result = MCPReadResourceResult.fromJson(json("""
                {"contents":[
                  {"uri":"file:///a","mimeType":"text/plain","text":"hello"},
                  {"uri":"file:///b","blob":"AAEC"},
                  {"uri":"file:///c"},
                  {"blob":"missing-uri"}
                ]}
                """));
        assertEquals(2, result.contents().size());
        assertInstanceOf(TextResourceContent.class, result.contents().get(0));
        assertInstanceOf(BlobResourceContent.class, result.contents().get(1));
        assertEquals(List.of("hello"), result.textContents().stream()
                .map(TextResourceContent::text).toList());
    }

    @Test
    void readResourceKeepsMetaAsAPlainMap() {
        MCPReadResourceResult result = MCPReadResourceResult.fromJson(
                json("{\"contents\":[{\"uri\":\"file:///a\",\"text\":\"x\",\"_meta\":{\"k\":1}}]}"));
        Map<String, Object> meta = ((TextResourceContent) result.contents().get(0)).meta();
        assertEquals(1, ((Number) meta.get("k")).intValue());
    }

    @Test
    void paramsEmitTheCursorAndExtraFieldsButNeverDuplicateTheCursor() {
        MCPListResourcesParams params = MCPListResourcesParams.of("c1", Map.of("pageSize", 5));
        JsonNode payload = params.toJson();
        assertEquals("c1", payload.get("cursor").asText());
        assertEquals(5, payload.get("pageSize").asInt());
        assertTrue(params.hasCursor());

        MCPListResourcesParams overriding =
                MCPListResourcesParams.of("c1", Map.of("cursor", "ignored"));
        assertEquals("c1", overriding.toJson().get("cursor").asText());
    }

    @Test
    void emptyParamsCarryNoCursor() {
        assertFalse(MCPListResourcesParams.EMPTY.hasCursor());
        assertTrue(MCPListResourcesParams.EMPTY.toJson().isEmpty());
    }

    @Test
    void callToolOptionsAbortBeforeTheRequestIsIssued() {
        MCPCallToolOptions aborted = MCPCallToolOptions.of(() -> true);
        assertTrue(aborted.isAborted());
        assertThrows(MCPCallToolOptions.MCPCallAbortedException.class, aborted::throwIfAborted);

        MCPCallToolOptions.NONE.throwIfAborted();
        assertFalse(MCPCallToolOptions.NONE.isAborted());
    }

    @Test
    void callToolOptionsOrElseCombinesSignals() {
        MCPCallToolOptions first = MCPCallToolOptions.of(() -> false);
        MCPCallToolOptions combined = first.orElse(() -> true);
        assertTrue(combined.isAborted());
        assertFalse(first.isAborted());
    }

    @Test
    void nullMemoizedValuesFallBackToNeverAborting() {
        MCPCallToolOptions options = new MCPCallToolOptions(null);
        assertFalse(options.isAborted());
    }
}
