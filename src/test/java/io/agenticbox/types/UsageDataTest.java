package io.agenticbox.types;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Construction and JSON round-trip tests for {@link UsageData} and {@link RequestUsageData}. */
class UsageDataTest {

    @Test
    void usageDataRoundTrips() {
        ObjectNode inputDetails = TypesJson.object();
        inputDetails.put("cached", 5);
        ObjectNode outputDetails = TypesJson.object();
        outputDetails.put("reasoning", 3);

        var entry = new UsageData.RequestUsageData(10, 4, "ep-1");
        var usage = new UsageData(1L, 10, 4, 14L, inputDetails, outputDetails, List.of(entry));

        ObjectNode json = usage.toJson();
        assertEquals(14, json.path("totalTokens").asLong());
        assertEquals(5, json.path("inputTokensDetails").path("cached").asLong());
        assertEquals(10, json.path("requestUsageEntries").path(0).path("inputTokens").asLong());

        var parsed = UsageData.fromJson(json);
        assertEquals(usage, parsed);
    }

    @Test
    void requestUsageDataRoundTrips() {
        var request = new UsageData.RequestUsageData(10, 4, 14L, null, null, "ep-1");
        ObjectNode json = request.toJson();
        assertEquals(14, json.path("totalTokens").asLong());
        assertEquals("ep-1", json.path("endpoint").asText());
        assertEquals(request, UsageData.RequestUsageData.fromJson(json));
    }

    @Test
    void requestUsageTotalTokensDefaultsToSum() {
        var request = new UsageData.RequestUsageData(10, 4, "ep-1");
        assertEquals(14, request.totalTokens());
        assertEquals(14, request.toJson().path("totalTokens").asLong());
    }

    @Test
    void negativeUsageRejected() {
        assertThrows(IllegalArgumentException.class, () -> new UsageData(0, -1));
        assertThrows(IllegalArgumentException.class, () -> new UsageData.RequestUsageData(-1, 0, "ep"));
    }

    @Test
    void tokenDetailsWrapsObjectNode() {
        ObjectNode value = TypesJson.object();
        value.put("cached", 1);
        var details = new UsageData.TokenDetails(value);
        assertEquals(1, details.value().path("cached").asLong());
    }

    @Test
    void missingRequiredTokensRejected() {
        ObjectNode json = TypesJson.object();
        json.put("outputTokens", 5);
        assertThrows(IllegalArgumentException.class, () -> UsageData.fromJson(json));
    }
}
