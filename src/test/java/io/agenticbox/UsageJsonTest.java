package io.agenticbox;

import static org.junit.jupiter.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;

class UsageJsonTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    private static JsonNode json(String source) {
        try {
            return JSON.readTree(source);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void parsesSnakeCaseWireFormat() {
        var usage = Model.Usage.fromJson(
                json("{\"requests\":2,\"input_tokens\":10,\"output_tokens\":20,\"total_tokens\":30}"));
        assertEquals(2, usage.requests());
        assertEquals(10, usage.inputTokens());
        assertEquals(20, usage.outputTokens());
        assertEquals(30L, usage.totalTokens().longValue());
    }

    @Test
    void parsesCamelCaseWireFormat() {
        var usage = Model.Usage.fromJson(
                json("{\"requests\":3,\"inputTokens\":5,\"outputTokens\":7,\"totalTokens\":12}"));
        assertEquals(3, usage.requests());
        assertEquals(5, usage.inputTokens());
        assertEquals(7, usage.outputTokens());
        assertEquals(12L, usage.totalTokens().longValue());
    }

    @Test
    void camelCaseWinsOverSnakeCase() {
        var usage = Model.Usage.fromJson(json("{\"inputTokens\":1,\"input_tokens\":99,\"output_tokens\":2}"));
        assertEquals(1, usage.inputTokens());
        assertEquals(2, usage.outputTokens());
    }

    @Test
    void defaultsRequestsToOneAndTotalToInputPlusOutput() {
        var usage = Model.Usage.fromJson(json("{\"input_tokens\":3,\"output_tokens\":4}"));
        assertEquals(1, usage.requests());
        assertEquals(3, usage.inputTokens());
        assertEquals(4, usage.outputTokens());
        assertEquals(7L, usage.totalTokens().longValue());
        assertTrue(usage.inputTokensDetails().isEmpty());
        assertTrue(usage.outputTokensDetails().isEmpty());
        assertTrue(usage.requestUsageEntries().isEmpty());
    }

    @Test
    void nullUsageMatchesTypeScriptUndefinedZeroes() {
        var usage = Model.Usage.fromJson(null);
        assertEquals(0, usage.requests());
        assertEquals(0, usage.inputTokens());
        assertEquals(0, usage.outputTokens());
        assertEquals(0L, usage.totalTokens().longValue());
        assertTrue(usage.inputTokensDetails().isEmpty());
        assertTrue(usage.requestUsageEntries().isEmpty());
    }

    @Test
    void detailsObjectProducesOneMapPerSide() {
        var usage = Model.Usage.fromJson(
                json("{\"inputTokensDetails\":{\"reasoning\":7},\"outputTokensDetails\":{\"reasoning\":3}}"));
        assertEquals(1, usage.inputTokensDetails().size());
        assertEquals(7L, usage.inputTokensDetails().get(0).get("reasoning").longValue());
        assertEquals(1, usage.outputTokensDetails().size());
        assertEquals(3L, usage.outputTokensDetails().get(0).get("reasoning").longValue());
    }

    @Test
    void detailsArrayProducesOneMapPerElement() {
        var usage = Model.Usage.fromJson(json(
                "{\"input_tokens_details\":[{\"reasoning\":1},{\"reasoning\":2}],\"output_tokens_details\":[{\"reasoning\":3}]}"));
        assertEquals(2, usage.inputTokensDetails().size());
        assertEquals(1L, usage.inputTokensDetails().get(0).get("reasoning").longValue());
        assertEquals(2L, usage.inputTokensDetails().get(1).get("reasoning").longValue());
        assertEquals(1, usage.outputTokensDetails().size());
        assertEquals(3L, usage.outputTokensDetails().get(0).get("reasoning").longValue());
    }

    @Test
    void requestEntriesAcceptCamelSnakeAndEndpoint() {
        var usage = Model.Usage.fromJson(json(
                "{\"requests\":2,\"input_tokens\":4,\"output_tokens\":6,\"total_tokens\":10,"
                + "\"request_usage_entries\":["
                + "{\"input_tokens\":2,\"output_tokens\":3,\"total_tokens\":5,"
                + "\"input_tokens_details\":{\"reasoning\":1},\"endpoint\":\"responses.create\"},"
                + "{\"inputTokens\":2,\"outputTokens\":3,\"totalTokens\":5,\"endpoint\":\"responses.compact\"}]}"));
        assertEquals(2, usage.requestUsageEntries().size());
        var first = usage.requestUsageEntries().get(0);
        assertEquals(2, first.inputTokens());
        assertEquals(3, first.outputTokens());
        assertEquals(5, first.totalTokens());
        assertEquals(1L, first.inputTokensDetails().get("reasoning").longValue());
        assertEquals("responses.create", first.endpoint());
        var second = usage.requestUsageEntries().get(1);
        assertEquals(2, second.inputTokens());
        assertEquals(3, second.outputTokens());
        assertEquals(5, second.totalTokens());
        assertEquals("responses.compact", second.endpoint());
    }

    @Test
    void requestUsageParsesCamelAndSnake() {
        var req = RequestUsage.fromJson(json(
                "{\"input_tokens\":2,\"output_tokens\":3,\"total_tokens\":5,"
                + "\"input_tokens_details\":{\"reasoning\":1},\"output_tokens_details\":{\"reasoning\":2},"
                + "\"endpoint\":\"responses.create\"}"));
        assertEquals(2, req.inputTokens());
        assertEquals(3, req.outputTokens());
        assertEquals(5, req.totalTokens());
        assertEquals(1L, req.inputTokensDetails().get("reasoning").longValue());
        assertEquals(2L, req.outputTokensDetails().get("reasoning").longValue());
        assertEquals("responses.create", req.endpoint());

        var camel = RequestUsage.fromJson(json("{\"inputTokens\":2,\"outputTokens\":3,\"totalTokens\":5}"));
        assertEquals(2, camel.inputTokens());
        assertEquals(3, camel.outputTokens());
        assertEquals(5, camel.totalTokens());
    }

    @Test
    void requestUsageDefaultsTotalAndDetails() {
        var req = RequestUsage.fromJson(json("{\"input_tokens\":4,\"output_tokens\":6}"));
        assertEquals(4, req.inputTokens());
        assertEquals(6, req.outputTokens());
        assertEquals(10, req.totalTokens());
        assertTrue(req.inputTokensDetails().isEmpty());
        assertTrue(req.outputTokensDetails().isEmpty());
        assertNull(req.endpoint());
    }

    @Test
    void negativeValuesThrowIllegalArgument() {
        assertThrows(IllegalArgumentException.class,
                () -> Model.Usage.fromJson(json("{\"input_tokens\":-1}")));
        assertThrows(IllegalArgumentException.class,
                () -> Model.Usage.fromJson(json("{\"requests\":-2,\"input_tokens\":1}")));
        assertThrows(IllegalArgumentException.class,
                () -> Model.Usage.fromJson(json("{\"input_tokens\":1,\"total_tokens\":-3}")));
        assertThrows(IllegalArgumentException.class,
                () -> RequestUsage.fromJson(json("{\"input_tokens\":-1}")));
        assertThrows(IllegalArgumentException.class,
                () -> RequestUsage.fromJson(json("{\"output_tokens_details\":{\"reasoning\":-2}}")));
    }

    @Test
    void malformedNonNumericValuesThrowIllegalArgument() {
        assertThrows(IllegalArgumentException.class,
                () -> Model.Usage.fromJson(json("{\"input_tokens\":\"lots\"}")));
        assertThrows(IllegalArgumentException.class,
                () -> RequestUsage.fromJson(json("{\"output_tokens\":\"many\"}")));
        assertThrows(IllegalArgumentException.class,
                () -> RequestUsage.fromJson(json("{\"input_tokens_details\":{\"reasoning\":\"high\"}}")));
        assertThrows(IllegalArgumentException.class,
                () -> Model.Usage.fromJson(json("{\"requests\":true}")));
    }

    @Test
    void fromJSONAliasMatchesFromJson() {
        assertEquals(Model.Usage.fromJson(json("{\"input_tokens\":1,\"output_tokens\":1}")),
                Model.Usage.fromJSON(json("{\"input_tokens\":1,\"output_tokens\":1}")));
        assertEquals(RequestUsage.fromJson(json("{\"input_tokens\":1,\"output_tokens\":1}")),
                RequestUsage.fromJSON(json("{\"input_tokens\":1,\"output_tokens\":1}")));
    }

    @Test
    void nonObjectNodeThrows() {
        assertThrows(IllegalArgumentException.class,
                () -> Model.Usage.fromJson(json("12")));
        assertThrows(IllegalArgumentException.class,
                () -> RequestUsage.fromJson(json("\"nope\"")));
    }
}
