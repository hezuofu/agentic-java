package io.agenticbox.tracing;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.agenticbox.Agent;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Pins the {@link SpanDataJson#serialize} ↔ {@link SpanDataJson#parse} round trip used when a
 * checkpoint stores a span, and {@link SpanDeserializer}'s fidelity: ids, parents, timing and the
 * runner task/turn spans that travel as flattened {@code custom} spans.
 */
class SpanDataJsonRoundTripTest {

    private static Trace trace() {
        return new Trace(new TraceOptions("trace_1", "Agent workflow", "group_1",
                Map.of("k", com.fasterxml.jackson.databind.node.TextNode.valueOf("v")),
                true, null), null);
    }

    private static SpanData roundTrip(SpanData data) {
        return SpanDataJson.parse(SpanDataJson.serialize(data));
    }

    @Test
    void agentSpanKeepsItsShape() {
        var parsed = assertInstanceOf(SpanData.AgentSpanData.class,
                roundTrip(new SpanData.AgentSpanData("writer", List.of("editor"), List.of("lookup"),
                        "report")));
        assertEquals("writer", parsed.name());
        assertEquals(List.of("editor"), parsed.handoffs());
        assertEquals(List.of("lookup"), parsed.tools());
        assertEquals("report", parsed.output_type());
    }

    @Test
    void runnerTaskAndTurnSpansSurviveTheCustomFlattening() {
        var task = assertInstanceOf(SpanData.TaskSpanData.class, roundTrip(new SpanData.TaskSpanData(
                "Agent workflow", new SpanData.TaskUsageData(7, 3, 1, 0, 2, 11))));
        assertEquals("Agent workflow", task.name());
        assertEquals(7, task.usage().input_tokens());
        assertEquals(2, task.usage().requests());
        assertEquals(11, task.usage().total_tokens());

        var turn = assertInstanceOf(SpanData.TurnSpanData.class, roundTrip(new SpanData.TurnSpanData(
                2, "writer", new SpanData.TurnUsageData(5, 4, 0, 2))));
        assertEquals(2, turn.turn());
        assertEquals("writer", turn.agent_name());
        assertEquals(4, turn.usage().output_tokens());
        assertEquals(2, turn.usage().cache_write_input_tokens());
    }

    @Test
    void taskAndTurnWithoutUsageComeBackWithoutUsage() {
        assertNull(assertInstanceOf(SpanData.TaskSpanData.class,
                roundTrip(new SpanData.TaskSpanData("Agent workflow", null))).usage());
        assertNull(assertInstanceOf(SpanData.TurnSpanData.class,
                roundTrip(new SpanData.TurnSpanData(1, "writer", null))).usage());
    }

    @Test
    void payloadSpansRoundTripFieldForField() {
        var function = assertInstanceOf(SpanData.FunctionSpanData.class, roundTrip(
                new SpanData.FunctionSpanData("lookup", "{\"q\":1}", "42", "{\"server\":\"a\"}")));
        assertEquals("lookup", function.name());
        assertEquals("{\"q\":1}", function.input());
        assertEquals("42", function.output());
        assertEquals("{\"server\":\"a\"}", function.mcp_data());

        var handoff = assertInstanceOf(SpanData.HandoffSpanData.class,
                roundTrip(new SpanData.HandoffSpanData("writer", "editor")));
        assertEquals("writer", handoff.from_agent());
        assertEquals("editor", handoff.to_agent());

        var guardrail = assertInstanceOf(SpanData.GuardrailSpanData.class,
                roundTrip(new SpanData.GuardrailSpanData("toxicity", true)));
        assertEquals("toxicity", guardrail.name());
        assertTrue(guardrail.triggered());

        var response = assertInstanceOf(SpanData.ResponseSpanData.class,
                roundTrip(new SpanData.ResponseSpanData("resp_1", Agent.json("in"), Agent.json("out"))));
        assertEquals("resp_1", response.response_id());
        assertEquals("in", response._input().asText());

        var custom = assertInstanceOf(SpanData.CustomSpanData.class,
                roundTrip(new SpanData.CustomSpanData("mine", Agent.json(Map.of("a", 1)))));
        assertEquals("mine", custom.name());
        assertEquals(1, custom.data().get("a").asInt());

        var mcp = assertInstanceOf(SpanData.MCPListToolsSpanData.class,
                roundTrip(new SpanData.MCPListToolsSpanData("server", List.of("a", "b"))));
        assertEquals("server", mcp.server());
        assertEquals(List.of("a", "b"), mcp.result());
    }

    @Test
    void audioSpansAreRestoredWithTheirAudio() {
        var transcription = assertInstanceOf(SpanData.TranscriptionSpanData.class,
                roundTrip(new SpanData.TranscriptionSpanData(
                        new SpanData.AudioData("AAAA", "wav"), "hello", "whisper", null)));
        assertEquals("AAAA", transcription.input().data());
        assertEquals("wav", transcription.input().format());
        assertEquals("hello", transcription.output());

        var speech = assertInstanceOf(SpanData.SpeechSpanData.class,
                roundTrip(new SpanData.SpeechSpanData("hello",
                        new SpanData.AudioData("BBBB", "mp3"), "tts", null)));
        assertEquals("hello", speech.input());
        assertEquals("BBBB", speech.output().data());
    }

    @Test
    void aDeserializedSpanKeepsIdentityParentAndError() {
        SpanData data = new SpanData.AgentSpanData("writer", List.of(), List.of("lookup"), "text");
        Span<SpanData> original = new Span<>(new SpanOptions<>("trace_1", "span_1", "span_0", data,
                null, "2026-01-01T00:00:00Z", "2026-01-01T00:00:01Z",
                new SpanError("boom", Agent.json(Map.of("why", "test"))), null),
                Tracing.getGlobalTraceProvider().processor());
        JsonNode json = original.toJson();

        Span<?> restored = SpanDeserializer.deserialize(trace(), json);

        assertEquals("span_1", restored.spanId());
        assertEquals("span_0", restored.parentId());
        assertEquals("trace_1", restored.traceId());
        assertEquals("2026-01-01T00:00:00Z", restored.startedAt());
        assertEquals("2026-01-01T00:00:01Z", restored.endedAt());
        assertEquals("boom", restored.error().message());
        assertEquals("test", restored.error().data().get("why").asText());
        assertEquals("writer", assertInstanceOf(SpanData.AgentSpanData.class,
                restored.spanData()).name());
    }

    @Test
    void aRestoredTraceKeepsItsIdentityAndMetadata() {
        Trace restored = Trace.fromJson(trace().toJson(), null);
        assertEquals("trace_1", restored.traceId());
        assertEquals("Agent workflow", restored.name());
        assertEquals("group_1", restored.groupId());
        assertEquals("v", restored.metadata().get("k").asText());
    }

    @Test
    void anUnknownPayloadTypeIsRejected() {
        JsonNode node = Agent.json(Map.of("type", "nope"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> SpanDataJson.parse(node));
    }
}
